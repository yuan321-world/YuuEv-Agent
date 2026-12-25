package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.entity.ChatMessage;
import com.yuuev.entity.ChatSession;
import com.yuuev.entity.GeneratedImage;
import com.yuuev.entity.MapItinerary;
import com.yuuev.entity.MapSavedPlace;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.mapper.GeneratedImageMapper;
import com.yuuev.mapper.MapItineraryMapper;
import com.yuuev.mapper.MapSavedPlaceMapper;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.UsageStatsVO;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class UserUsageService {

    private static final DateTimeFormatter DAY_LABEL_FMT = DateTimeFormatter.ofPattern("MM-dd");
    private static final DateTimeFormatter FULL_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final int ALL_TIME_MAX_TREND_DAYS = 30;
    private static final int ALL_TIME_MIN_TREND_DAYS = 7;

    private final SysUserMapper sysUserMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final GeneratedImageMapper generatedImageMapper;
    private final MapSavedPlaceMapper mapSavedPlaceMapper;
    private final MapItineraryMapper mapItineraryMapper;

    public UserUsageService(
            SysUserMapper sysUserMapper,
            ChatSessionMapper chatSessionMapper,
            ChatMessageMapper chatMessageMapper,
            GeneratedImageMapper generatedImageMapper,
            MapSavedPlaceMapper mapSavedPlaceMapper,
            MapItineraryMapper mapItineraryMapper
    ) {
        this.sysUserMapper = sysUserMapper;
        this.chatSessionMapper = chatSessionMapper;
        this.chatMessageMapper = chatMessageMapper;
        this.generatedImageMapper = generatedImageMapper;
        this.mapSavedPlaceMapper = mapSavedPlaceMapper;
        this.mapItineraryMapper = mapItineraryMapper;
    }

    public UsageStatsVO getUsageStats(Long userId, Integer requestedDays) {
        return getUsageStats(userId, requestedDays, LocalDate.now());
    }

    UsageStatsVO getUsageStats(Long userId, Integer requestedDays, LocalDate today) {
        SysUser user = requireActiveUser(userId);
        int days = normalizeDays(requestedDays);
        LocalDateTime rangeStart = days > 0 ? today.minusDays(days - 1L).atStartOfDay() : null;

        List<ChatSession> sessions = chatSessionMapper.selectList(
                new QueryWrapper<ChatSession>()
                        .select("id", "model_id", "created_at", "updated_at")
                        .eq("user_id", userId)
        );
        Map<Long, String> sessionModelMap = new HashMap<>();
        Set<Long> activeSessionIds = new HashSet<>();
        for (ChatSession session : sessions) {
            if (session.getId() != null) {
                sessionModelMap.put(session.getId(), normalizeModelName(session.getModelId()));
                if (rangeStart == null || (session.getCreatedAt() != null && !session.getCreatedAt().isBefore(rangeStart))) {
                    activeSessionIds.add(session.getId());
                }
            }
        }

        QueryWrapper<ChatMessage> msgQuery = new QueryWrapper<ChatMessage>()
                .select("id", "session_id", "role", "prompt_tokens", "completion_tokens", "created_at")
                .eq("user_id", userId);
        if (rangeStart != null) {
            msgQuery.ge("created_at", rangeStart);
        }
        List<ChatMessage> messages = chatMessageMapper.selectList(msgQuery);

        QueryWrapper<GeneratedImage> imgQuery = new QueryWrapper<GeneratedImage>()
                .select("id", "session_id", "model_id", "created_at")
                .eq("user_id", userId);
        if (rangeStart != null) {
            imgQuery.ge("created_at", rangeStart);
        }
        List<GeneratedImage> images = generatedImageMapper.selectList(imgQuery);

        LambdaQueryWrapper<MapSavedPlace> placeQuery = new LambdaQueryWrapper<MapSavedPlace>()
                .eq(MapSavedPlace::getUserId, userId);
        if (rangeStart != null) {
            placeQuery.ge(MapSavedPlace::getCreatedAt, rangeStart);
        }
        long savedPlaceCount = safeCount(mapSavedPlaceMapper.selectCount(placeQuery));

        LambdaQueryWrapper<MapItinerary> itineraryQuery = new LambdaQueryWrapper<MapItinerary>()
                .eq(MapItinerary::getUserId, userId);
        if (rangeStart != null) {
            itineraryQuery.ge(MapItinerary::getCreatedAt, rangeStart);
        }
        long itineraryCount = safeCount(mapItineraryMapper.selectCount(itineraryQuery));

        long promptTokens = 0L;
        long completionTokens = 0L;
        long assistantReplyCount = 0L;
        long userMessageCount = 0L;
        LocalDate earliestActivityDate = null;

        Map<String, ModelAccumulator> chatModelMap = new HashMap<>();

        for (ChatMessage msg : messages) {
            if (msg.getSessionId() != null) {
                activeSessionIds.add(msg.getSessionId());
            }
            if (msg.getCreatedAt() != null) {
                LocalDate msgDate = msg.getCreatedAt().toLocalDate();
                if (earliestActivityDate == null || msgDate.isBefore(earliestActivityDate)) {
                    earliestActivityDate = msgDate;
                }
            }
            if ("user".equalsIgnoreCase(msg.getRole())) {
                userMessageCount++;
                continue;
            }
            if (!"assistant".equalsIgnoreCase(msg.getRole())) {
                continue;
            }
            assistantReplyCount++;
            long pTok = safeNonNegative(msg.getPromptTokens());
            long cTok = safeNonNegative(msg.getCompletionTokens());
            promptTokens += pTok;
            completionTokens += cTok;

            String modelId = sessionModelMap.getOrDefault(msg.getSessionId(), "未记录模型");
            ModelAccumulator acc = chatModelMap.computeIfAbsent(modelId, k -> new ModelAccumulator());
            acc.promptTokens += pTok;
            acc.completionTokens += cTok;
            acc.replyCount += 1L;
        }

        long chatImageCount = 0L;
        long studioImageCount = 0L;
        Map<String, Long> imageModelCountMap = new HashMap<>();
        for (GeneratedImage image : images) {
            if (image.getSessionId() != null) {
                chatImageCount++;
            } else {
                studioImageCount++;
            }
            if (image.getCreatedAt() != null) {
                LocalDate imgDate = image.getCreatedAt().toLocalDate();
                if (earliestActivityDate == null || imgDate.isBefore(earliestActivityDate)) {
                    earliestActivityDate = imgDate;
                }
            }
            String imgModel = normalizeModelName(image.getModelId());
            imageModelCountMap.merge(imgModel, 1L, Long::sum);
        }

        long activeMessageTokens = promptTokens + completionTokens;
        long lifetimeTokens = user.getTotalTokens() != null ? Math.max(0L, user.getTotalTokens()) : 0L;
        long archivedTokens = (days == 0 && lifetimeTokens > activeMessageTokens)
                ? (lifetimeTokens - activeMessageTokens)
                : 0L;
        long overviewTotalTokens = days == 0
                ? Math.max(activeMessageTokens, lifetimeTokens)
                : activeMessageTokens;

        String trendGranularity = (days == 1) ? "HOUR" : "DAY";
        List<UsageStatsVO.TrendPoint> trend = buildTrend(days, today, earliestActivityDate, messages, images);

        List<UsageStatsVO.ModelUsageItem> chatModels = buildChatModels(chatModelMap, activeMessageTokens, assistantReplyCount);
        List<UsageStatsVO.ImageModelUsageItem> imageModels = buildImageModels(imageModelCountMap, images.size());

        UsageStatsVO.Overview overview = UsageStatsVO.Overview.builder()
                .totalTokens(overviewTotalTokens)
                .promptTokens(promptTokens)
                .completionTokens(completionTokens)
                .archivedTokens(archivedTokens)
                .sessionCount(activeSessionIds.size())
                .assistantReplyCount(assistantReplyCount)
                .userMessageCount(userMessageCount)
                .imageCount(images.size())
                .chatImageCount(chatImageCount)
                .studioImageCount(studioImageCount)
                .savedPlaceCount(savedPlaceCount)
                .itineraryCount(itineraryCount)
                .build();

        return UsageStatsVO.builder()
                .days(days)
                .trendGranularity(trendGranularity)
                .lifetimeTotalTokens(lifetimeTokens)
                .overview(overview)
                .trend(trend)
                .chatModels(chatModels)
                .imageModels(imageModels)
                .build();
    }

    private List<UsageStatsVO.TrendPoint> buildTrend(
            int days,
            LocalDate today,
            LocalDate earliestActivityDate,
            List<ChatMessage> messages,
            List<GeneratedImage> images
    ) {
        if (days == 1) {
            return buildHourlyTrend(today, messages, images);
        }

        LocalDate startDate;
        if (days > 1) {
            startDate = today.minusDays(days - 1L);
        } else {
            LocalDate minStart = today.minusDays(ALL_TIME_MIN_TREND_DAYS - 1L);
            LocalDate maxStart = today.minusDays(ALL_TIME_MAX_TREND_DAYS - 1L);
            if (earliestActivityDate == null || earliestActivityDate.isAfter(minStart)) {
                startDate = minStart;
            } else if (earliestActivityDate.isBefore(maxStart)) {
                startDate = maxStart;
            } else {
                startDate = earliestActivityDate;
            }
        }

        Map<LocalDate, TrendAccumulator> buckets = new LinkedHashMap<>();
        for (LocalDate d = startDate; !d.isAfter(today); d = d.plusDays(1)) {
            buckets.put(d, new TrendAccumulator());
        }

        for (ChatMessage msg : messages) {
            if (!"assistant".equalsIgnoreCase(msg.getRole()) || msg.getCreatedAt() == null) {
                continue;
            }
            TrendAccumulator bucket = buckets.get(msg.getCreatedAt().toLocalDate());
            if (bucket != null) {
                bucket.promptTokens += safeNonNegative(msg.getPromptTokens());
                bucket.completionTokens += safeNonNegative(msg.getCompletionTokens());
                bucket.replyCount += 1L;
            }
        }

        for (GeneratedImage image : images) {
            if (image.getCreatedAt() == null) {
                continue;
            }
            TrendAccumulator bucket = buckets.get(image.getCreatedAt().toLocalDate());
            if (bucket != null) {
                bucket.imageCount += 1L;
            }
        }

        List<UsageStatsVO.TrendPoint> result = new ArrayList<>(buckets.size());
        for (Map.Entry<LocalDate, TrendAccumulator> entry : buckets.entrySet()) {
            LocalDate d = entry.getKey();
            TrendAccumulator acc = entry.getValue();
            result.add(UsageStatsVO.TrendPoint.builder()
                    .label(d.format(DAY_LABEL_FMT))
                    .fullDate(d.format(FULL_DATE_FMT))
                    .promptTokens(acc.promptTokens)
                    .completionTokens(acc.completionTokens)
                    .totalTokens(acc.promptTokens + acc.completionTokens)
                    .replyCount(acc.replyCount)
                    .imageCount(acc.imageCount)
                    .build());
        }
        return result;
    }

    private List<UsageStatsVO.TrendPoint> buildHourlyTrend(
            LocalDate today,
            List<ChatMessage> messages,
            List<GeneratedImage> images
    ) {
        TrendAccumulator[] hours = new TrendAccumulator[24];
        for (int h = 0; h < 24; h++) {
            hours[h] = new TrendAccumulator();
        }

        for (ChatMessage msg : messages) {
            if (!"assistant".equalsIgnoreCase(msg.getRole()) || msg.getCreatedAt() == null) {
                continue;
            }
            if (!today.equals(msg.getCreatedAt().toLocalDate())) {
                continue;
            }
            int hour = msg.getCreatedAt().getHour();
            hours[hour].promptTokens += safeNonNegative(msg.getPromptTokens());
            hours[hour].completionTokens += safeNonNegative(msg.getCompletionTokens());
            hours[hour].replyCount += 1L;
        }

        for (GeneratedImage image : images) {
            if (image.getCreatedAt() == null || !today.equals(image.getCreatedAt().toLocalDate())) {
                continue;
            }
            int hour = image.getCreatedAt().getHour();
            hours[hour].imageCount += 1L;
        }

        String dateStr = today.format(FULL_DATE_FMT);
        List<UsageStatsVO.TrendPoint> result = new ArrayList<>(24);
        for (int h = 0; h < 24; h++) {
            String hourStr = String.format("%02d:00", h);
            TrendAccumulator acc = hours[h];
            result.add(UsageStatsVO.TrendPoint.builder()
                    .label(hourStr)
                    .fullDate(dateStr + " " + hourStr)
                    .promptTokens(acc.promptTokens)
                    .completionTokens(acc.completionTokens)
                    .totalTokens(acc.promptTokens + acc.completionTokens)
                    .replyCount(acc.replyCount)
                    .imageCount(acc.imageCount)
                    .build());
        }
        return result;
    }

    private List<UsageStatsVO.ModelUsageItem> buildChatModels(
            Map<String, ModelAccumulator> map,
            long totalMessageTokens,
            long totalReplies
    ) {
        return map.entrySet().stream()
                .map(entry -> {
                    ModelAccumulator acc = entry.getValue();
                    long total = acc.promptTokens + acc.completionTokens;
                    double share;
                    if (totalMessageTokens > 0) {
                        share = roundOneDecimal((total * 100.0) / totalMessageTokens);
                    } else if (totalReplies > 0) {
                        share = roundOneDecimal((acc.replyCount * 100.0) / totalReplies);
                    } else {
                        share = 0.0;
                    }
                    return UsageStatsVO.ModelUsageItem.builder()
                            .modelId(entry.getKey())
                            .promptTokens(acc.promptTokens)
                            .completionTokens(acc.completionTokens)
                            .totalTokens(total)
                            .replyCount(acc.replyCount)
                            .sharePercent(share)
                            .build();
                })
                .sorted(Comparator
                        .comparingLong(UsageStatsVO.ModelUsageItem::getTotalTokens).reversed()
                        .thenComparing(Comparator.comparingLong(UsageStatsVO.ModelUsageItem::getReplyCount).reversed())
                        .thenComparing(UsageStatsVO.ModelUsageItem::getModelId))
                .toList();
    }

    private List<UsageStatsVO.ImageModelUsageItem> buildImageModels(
            Map<String, Long> countMap,
            long totalImages
    ) {
        return countMap.entrySet().stream()
                .map(entry -> UsageStatsVO.ImageModelUsageItem.builder()
                        .modelId(entry.getKey())
                        .imageCount(entry.getValue())
                        .sharePercent(totalImages > 0 ? roundOneDecimal((entry.getValue() * 100.0) / totalImages) : 0.0)
                        .build())
                .sorted(Comparator
                        .comparingLong(UsageStatsVO.ImageModelUsageItem::getImageCount).reversed()
                        .thenComparing(UsageStatsVO.ImageModelUsageItem::getModelId))
                .toList();
    }

    private int normalizeDays(Integer requestedDays) {
        if (requestedDays == null) {
            return 7;
        }
        return switch (requestedDays) {
            case 0, 1, 7, 30 -> requestedDays;
            default -> 7;
        };
    }

    private String normalizeModelName(String modelId) {
        return (modelId == null || modelId.isBlank()) ? "未记录模型" : modelId.trim();
    }

    private long safeNonNegative(Integer value) {
        return value == null ? 0L : Math.max(0L, value.longValue());
    }

    private long safeCount(Long count) {
        return count == null ? 0L : Math.max(0L, count);
    }

    private double roundOneDecimal(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private SysUser requireActiveUser(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getStatus() == null || user.getStatus() != 1) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "用户不存在或已禁用");
        }
        return user;
    }

    private static final class TrendAccumulator {
        long promptTokens;
        long completionTokens;
        long replyCount;
        long imageCount;
    }

    private static final class ModelAccumulator {
        long promptTokens;
        long completionTokens;
        long replyCount;
    }
}
