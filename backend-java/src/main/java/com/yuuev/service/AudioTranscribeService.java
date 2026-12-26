package com.yuuev.service;

import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.vo.AudioTranscribeVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;

@Slf4j
@Service
public class AudioTranscribeService {

    private static final long MAX_AUDIO_BYTES = 10L * 1024 * 1024;
    private static final int GUEST_DAILY_ASR_LIMIT = 800;
    private static final String GUEST_ASR_KEY_PREFIX = "yuuev:asr:guest:";
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.BASIC_ISO_DATE;

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "webm", "ogg", "opus", "wav", "mp3", "mp4", "m4a", "aac", "flac"
    );

    private final PythonEngineClient pythonEngineClient;
    private final StringRedisTemplate redisTemplate;

    public AudioTranscribeService(
            PythonEngineClient pythonEngineClient,
            StringRedisTemplate redisTemplate
    ) {
        this.pythonEngineClient = pythonEngineClient;
        this.redisTemplate = redisTemplate;
    }

    public AudioTranscribeVO transcribe(Long userId, String clientIp, MultipartFile file, String language) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "未收到录音文件，请重新录制");
        }
        if (file.getSize() > MAX_AUDIO_BYTES) {
            throw new BizException(ErrorCode.BAD_REQUEST, "单次录音不能超过 10MB，请分段录制");
        }

        String originalName = file.getOriginalFilename();
        String safeName = (originalName != null && !originalName.isBlank()) ? originalName.trim() : "voice.webm";
        String contentType = file.getContentType();
        if (!isSupportedAudio(safeName, contentType)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持的音频格式，请使用浏览器麦克风直接录制");
        }

        if (userId == null) {
            enforceGuestDailyLimit(clientIp);
        }

        byte[] audioBytes;
        try {
            audioBytes = file.getBytes();
        } catch (IOException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, "读取录音数据失败，请重试");
        }
        if (audioBytes.length == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "录音内容为空，请重新录制");
        }

        String normalizedLang = (language != null && !language.isBlank()) ? language.trim() : "auto";
        PythonEngineClient.PythonAudioTranscribeResponse resp = pythonEngineClient.transcribeAudio(
                audioBytes,
                safeName,
                (contentType != null && !contentType.isBlank()) ? contentType : "audio/webm",
                normalizedLang
        );

        return AudioTranscribeVO.builder()
                .text(resp.text() != null ? resp.text().trim() : "")
                .language(resp.language() != null ? resp.language() : normalizedLang)
                .durationMs(resp.durationMs())
                .elapsedMs(resp.elapsedMs())
                .engine(resp.engine() != null ? resp.engine() : "sense-voice-int8")
                .build();
    }

    private boolean isSupportedAudio(String filename, String contentType) {
        if (contentType != null) {
            String lowerMime = contentType.toLowerCase(Locale.ROOT);
            if (lowerMime.startsWith("audio/") || lowerMime.equals("video/webm") || lowerMime.equals("application/octet-stream")) {
                return true;
            }
        }
        int dot = filename.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < filename.length()) {
            String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
            return ALLOWED_EXTENSIONS.contains(ext);
        }
        return false;
    }

    private void enforceGuestDailyLimit(String clientIp) {
        String ip = (clientIp != null && !clientIp.isBlank()) ? clientIp.trim() : "unknown";
        String key = GUEST_ASR_KEY_PREFIX + LocalDate.now().format(DAY_FMT) + ":" + ip;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, Duration.ofDays(2));
            }
            if (count != null && count > GUEST_DAILY_ASR_LIMIT) {
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "今日游客语音识别次数已达上限，登录后可不限次使用");
            }
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.debug("Redis guest ASR rate-limit unavailable, fail-open: {}", ex.getMessage());
        }
    }
}
