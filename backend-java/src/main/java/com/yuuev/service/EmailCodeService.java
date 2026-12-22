package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.EmailCodeRequest;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.EmailCodeVO;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;

@Slf4j
@Service
public class EmailCodeService {

    public static final String EMAIL_CODE_PREFIX = "yuuev:email:code:";
    public static final String EMAIL_COOL_PREFIX = "yuuev:email:cool:";
    public static final int CODE_TTL_SECONDS = 300;
    public static final int COOLDOWN_SECONDS = 60;

    private final SecureRandom secureRandom = new SecureRandom();
    private final StringRedisTemplate redisTemplate;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final AppProperties properties;
    private final CaptchaService captchaService;
    private final SysUserMapper sysUserMapper;
    private final String mailUsername;
    private final String mailPassword;

    public EmailCodeService(
            StringRedisTemplate redisTemplate,
            ObjectProvider<JavaMailSender> mailSenderProvider,
            AppProperties properties,
            CaptchaService captchaService,
            SysUserMapper sysUserMapper,
            @Value("${spring.mail.username:}") String mailUsername,
            @Value("${spring.mail.password:}") String mailPassword
    ) {
        this.redisTemplate = redisTemplate;
        this.mailSenderProvider = mailSenderProvider;
        this.properties = properties;
        this.captchaService = captchaService;
        this.sysUserMapper = sysUserMapper;
        this.mailUsername = mailUsername;
        this.mailPassword = mailPassword;
    }

    public EmailCodeVO sendEmailCode(EmailCodeRequest request) {
        String normalizedEmail = request.getEmail().trim().toLowerCase(Locale.ROOT);
        String purpose = request.getPurpose().trim().toLowerCase(Locale.ROOT);

        // Mandatory one-time slider captcha verification before sending email
        captchaService.consumePassToken(request.getCaptchaToken());

        String coolKey = EMAIL_COOL_PREFIX + normalizedEmail;
        Boolean coolExists = redisTemplate.hasKey(coolKey);
        if (Boolean.TRUE.equals(coolExists)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "验证码发送过于频繁，请 60 秒后再试");
        }

        Long existingCount = sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getEmail, normalizedEmail)
        );
        if ("register".equals(purpose) && existingCount != null && existingCount > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该邮箱已注册，请直接登录或找回密码");
        }
        if ("reset".equals(purpose) && (existingCount == null || existingCount == 0)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该邮箱尚未注册账号");
        }

        String code = String.format("%06d", secureRandom.nextInt(1_000_000));
        String codeKey = buildCodeKey(purpose, normalizedEmail);

        redisTemplate.opsForValue().set(codeKey, code, Duration.ofSeconds(CODE_TTL_SECONDS));
        redisTemplate.opsForValue().set(coolKey, "1", Duration.ofSeconds(COOLDOWN_SECONDS));

        boolean devFallbackUsed = false;
        if (hasRealSmtpConfig()) {
            try {
                deliverSmtpEmail(normalizedEmail, purpose, code);
            } catch (Exception ex) {
                redisTemplate.delete(codeKey);
                redisTemplate.delete(coolKey);
                log.error("Failed to send SMTP email to {}: {}", normalizedEmail, ex.getMessage());
                throw new BizException(ErrorCode.UPSTREAM_ERROR, "邮件发送失败，请稍后重试或检查 SMTP 配置");
            }
        } else if (properties.getMail().isDevLogOnly()) {
            devFallbackUsed = true;
            log.warn("[DEV MAIL FALLBACK] purpose={} email={} code={} (valid 5 min)", purpose, normalizedEmail, code);
        } else {
            redisTemplate.delete(codeKey);
            redisTemplate.delete(coolKey);
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "尚未配置 SMTP 邮件服务，请在 .env 中配置 MAIL_USERNAME 与 MAIL_PASSWORD");
        }

        return EmailCodeVO.builder()
                .cooldownSeconds(COOLDOWN_SECONDS)
                .expiresInSeconds(CODE_TTL_SECONDS)
                .devLogOnly(devFallbackUsed)
                .build();
    }

    public void verifyAndConsumeCode(String purpose, String email, String inputCode) {
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        String codeKey = buildCodeKey(purpose, normalizedEmail);
        String expected = redisTemplate.opsForValue().get(codeKey);
        if (expected == null || expected.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "邮箱验证码已过期或不存在，请重新获取");
        }
        boolean matched = MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                inputCode.trim().getBytes(StandardCharsets.UTF_8)
        );
        if (!matched) {
            throw new BizException(ErrorCode.BAD_REQUEST, "邮箱验证码错误");
        }
        redisTemplate.delete(codeKey);
    }

    private String buildCodeKey(String purpose, String normalizedEmail) {
        return EMAIL_CODE_PREFIX + purpose + ":" + normalizedEmail;
    }

    private boolean hasRealSmtpConfig() {
        return mailUsername != null && !mailUsername.isBlank()
                && !mailUsername.startsWith("your_")
                && mailPassword != null && !mailPassword.isBlank()
                && !mailPassword.startsWith("your_");
    }

    private void deliverSmtpEmail(String toEmail, String purpose, String code) throws Exception {
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null) {
            throw new IllegalStateException("JavaMailSender bean unavailable");
        }
        String actionLabel = "register".equals(purpose) ? "注册账号" : "重置密码";
        MimeMessage mimeMessage = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, false, StandardCharsets.UTF_8.name());
        helper.setFrom(mailUsername, properties.getMail().getFromName());
        helper.setTo(toEmail);
        helper.setSubject("[YuuEv] 您的" + actionLabel + "验证码：" + code);
        String body = """
                <div style="font-family:-apple-system,BlinkMacSystemFont,'PingFang SC',sans-serif;max-width:480px;margin:0 auto;padding:24px;color:#171717;">
                  <h2 style="font-size:18px;font-weight:600;margin:0 0 12px;">YuuEv 安全验证</h2>
                  <p style="font-size:14px;line-height:1.6;color:#525252;margin:0 0 16px;">您正在进行<strong>%s</strong>操作，6 位一次性验证码如下（5 分钟内有效）：</p>
                  <div style="font-size:28px;font-weight:700;letter-spacing:6px;padding:14px 20px;background:#f5f5f5;border-radius:10px;text-align:center;color:#111111;">%s</div>
                  <p style="font-size:12px;color:#737373;margin:16px 0 0;">如非本人操作，请忽略此邮件。</p>
                </div>
                """.formatted(actionLabel, code);
        helper.setText(body, true);
        sender.send(mimeMessage);
    }
}
