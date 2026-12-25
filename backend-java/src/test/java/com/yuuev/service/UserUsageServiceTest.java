package com.yuuev.service;

import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.entity.ChatMessage;
import com.yuuev.entity.ChatSession;
import com.yuuev.entity.GeneratedImage;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.mapper.GeneratedImageMapper;
import com.yuuev.mapper.MapItineraryMapper;
import com.yuuev.mapper.MapSavedPlaceMapper;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.UsageStatsVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserUsageServiceTest {

    private static final LocalDate FIXED_TODAY = LocalDate.of(2026, 12, 25);

    private SysUserMapper sysUserMapper;
    private ChatSessionMapper chatSessionMapper;
    private ChatMessageMapper chatMessageMapper;
    private GeneratedImageMapper generatedImageMapper;
    private MapSavedPlaceMapper mapSavedPlaceMapper;
    private MapItineraryMapper mapItineraryMapper;
    private UserUsageService usageService;

    @BeforeEach
    void setUp() {
        sysUserMapper = mock(SysUserMapper.class);
        chatSessionMapper = mock(ChatSessionMapper.class);
        chatMessageMapper = mock(ChatMessageMapper.class);
        generatedImageMapper = mock(GeneratedImageMapper.class);
        mapSavedPlaceMapper = mock(MapSavedPlaceMapper.class);
        mapItineraryMapper = mock(MapItineraryMapper.class);

        usageService = new UserUsageService(
                sysUserMapper,
                chatSessionMapper,
                chatMessageMapper,
                generatedImageMapper,
                mapSavedPlaceMapper,
                mapItineraryMapper
        );
    }

    @Test
    void aggregatesSevenDayOverviewTrendAndModels() {
        SysUser user = activeUser(7L, 54728L);
        when(sysUserMapper.selectById(7L)).thenReturn(user);

        ChatSession s1 = new ChatSession();
        s1.setId(101L);
        s1.setModelId("glm-4.5-flash");
        s1.setCreatedAt(LocalDateTime.of(2026, 12, 24, 9, 0));

        ChatSession s2 = new ChatSession();
        s2.setId(102L);
        s2.setModelId("deepseek-chat");
        s2.setCreatedAt(LocalDateTime.of(2026, 12, 25, 8, 30));
        when(chatSessionMapper.selectList(any())).thenReturn(List.of(s1, s2));

        ChatMessage u1 = new ChatMessage();
        u1.setSessionId(101L);
        u1.setRole("user");
        u1.setCreatedAt(LocalDateTime.of(2026, 12, 24, 9, 1));

        ChatMessage a1 = new ChatMessage();
        a1.setSessionId(101L);
        a1.setRole("assistant");
        a1.setPromptTokens(1200);
        a1.setCompletionTokens(800);
        a1.setCreatedAt(LocalDateTime.of(2026, 12, 24, 9, 2));

        ChatMessage a2 = new ChatMessage();
        a2.setSessionId(102L);
        a2.setRole("assistant");
        a2.setPromptTokens(3000);
        a2.setCompletionTokens(5000);
        a2.setCreatedAt(LocalDateTime.of(2026, 12, 25, 9, 15));
        when(chatMessageMapper.selectList(any())).thenReturn(List.of(u1, a1, a2));

        GeneratedImage img1 = new GeneratedImage();
        img1.setId(1L);
        img1.setSessionId(102L);
        img1.setModelId("cogview-3-flash");
        img1.setCreatedAt(LocalDateTime.of(2026, 12, 25, 9, 20));

        GeneratedImage img2 = new GeneratedImage();
        img2.setId(2L);
        img2.setSessionId(null);
        img2.setModelId("cogview-3-flash");
        img2.setCreatedAt(LocalDateTime.of(2026, 12, 25, 9, 40));
        when(generatedImageMapper.selectList(any())).thenReturn(List.of(img1, img2));
        when(mapSavedPlaceMapper.selectCount(any())).thenReturn(4L);
        when(mapItineraryMapper.selectCount(any())).thenReturn(2L);

        UsageStatsVO stats = usageService.getUsageStats(7L, 7, FIXED_TODAY);

        assertThat(stats.getDays()).isEqualTo(7);
        assertThat(stats.getTrendGranularity()).isEqualTo("DAY");
        assertThat(stats.getLifetimeTotalTokens()).isEqualTo(54728L);

        assertThat(stats.getOverview().getTotalTokens()).isEqualTo(10000L);
        assertThat(stats.getOverview().getPromptTokens()).isEqualTo(4200L);
        assertThat(stats.getOverview().getCompletionTokens()).isEqualTo(5800L);
        assertThat(stats.getOverview().getArchivedTokens()).isZero();
        assertThat(stats.getOverview().getSessionCount()).isEqualTo(2L);
        assertThat(stats.getOverview().getAssistantReplyCount()).isEqualTo(2L);
        assertThat(stats.getOverview().getUserMessageCount()).isEqualTo(1L);
        assertThat(stats.getOverview().getImageCount()).isEqualTo(2L);
        assertThat(stats.getOverview().getChatImageCount()).isEqualTo(1L);
        assertThat(stats.getOverview().getStudioImageCount()).isEqualTo(1L);
        assertThat(stats.getOverview().getSavedPlaceCount()).isEqualTo(4L);
        assertThat(stats.getOverview().getItineraryCount()).isEqualTo(2L);

        assertThat(stats.getTrend()).hasSize(7);
        assertThat(stats.getTrend().get(5).getFullDate()).isEqualTo("2026-12-24");
        assertThat(stats.getTrend().get(5).getTotalTokens()).isEqualTo(2000L);
        assertThat(stats.getTrend().get(6).getFullDate()).isEqualTo("2026-12-25");
        assertThat(stats.getTrend().get(6).getTotalTokens()).isEqualTo(8000L);
        assertThat(stats.getTrend().get(6).getImageCount()).isEqualTo(2L);

        assertThat(stats.getChatModels()).hasSize(2);
        assertThat(stats.getChatModels().get(0).getModelId()).isEqualTo("deepseek-chat");
        assertThat(stats.getChatModels().get(0).getSharePercent()).isEqualTo(80.0);
        assertThat(stats.getChatModels().get(1).getModelId()).isEqualTo("glm-4.5-flash");
        assertThat(stats.getChatModels().get(1).getSharePercent()).isEqualTo(20.0);

        assertThat(stats.getImageModels()).hasSize(1);
        assertThat(stats.getImageModels().get(0).getModelId()).isEqualTo("cogview-3-flash");
        assertThat(stats.getImageModels().get(0).getSharePercent()).isEqualTo(100.0);
    }

    @Test
    void buildsTwentyFourHourTrendForTodayAndPreservesArchivedLifetimeTokensForAllTime() {
        SysUser user = activeUser(9L, 5000L);
        when(sysUserMapper.selectById(9L)).thenReturn(user);
        when(chatSessionMapper.selectList(any())).thenReturn(List.of());

        ChatMessage msg = new ChatMessage();
        msg.setSessionId(200L);
        msg.setRole("assistant");
        msg.setPromptTokens(400);
        msg.setCompletionTokens(600);
        msg.setCreatedAt(LocalDateTime.of(2026, 12, 25, 9, 45));
        when(chatMessageMapper.selectList(any())).thenReturn(List.of(msg));
        when(generatedImageMapper.selectList(any())).thenReturn(List.of());
        when(mapSavedPlaceMapper.selectCount(any())).thenReturn(0L);
        when(mapItineraryMapper.selectCount(any())).thenReturn(0L);

        UsageStatsVO todayStats = usageService.getUsageStats(9L, 1, FIXED_TODAY);
        assertThat(todayStats.getTrendGranularity()).isEqualTo("HOUR");
        assertThat(todayStats.getTrend()).hasSize(24);
        assertThat(todayStats.getTrend().get(9).getLabel()).isEqualTo("09:00");
        assertThat(todayStats.getTrend().get(9).getTotalTokens()).isEqualTo(1000L);

        UsageStatsVO allTimeStats = usageService.getUsageStats(9L, 0, FIXED_TODAY);
        assertThat(allTimeStats.getOverview().getTotalTokens()).isEqualTo(5000L);
        assertThat(allTimeStats.getOverview().getArchivedTokens()).isEqualTo(4000L);
        assertThat(allTimeStats.getTrend()).hasSize(7);
    }

    @Test
    void rejectsDisabledOrMissingUser() {
        when(sysUserMapper.selectById(99L)).thenReturn(null);
        assertThatThrownBy(() -> usageService.getUsageStats(99L, 7))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }

    private SysUser activeUser(Long id, Long totalTokens) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername("tester");
        user.setNickname("Tester");
        user.setStatus(1);
        user.setTotalTokens(totalTokens);
        return user;
    }
}
