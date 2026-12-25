package com.yuuev.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.UpdateSessionRequest;
import com.yuuev.entity.ChatSession;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.vo.ChatSessionVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatSessionServiceTest {

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private ChatSessionService sessionService;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        sessionService = new ChatSessionService(
                sessionMapper,
                messageMapper,
                mock(ImageService.class),
                mock(ExtensionService.class),
                mock(StringRedisTemplate.class),
                new AppProperties(),
                new ObjectMapper()
        );
    }

    @Test
    void archivingPinnedSessionClearsPinAndUnarchivingRestoresIt() {
        ChatSession row = new ChatSession();
        row.setId(42L);
        row.setUserId(7L);
        row.setTitle("南京攻略");
        row.setReasoningEffort("high");
        row.setIsPinned(1);
        row.setIsArchived(0);
        row.setCreatedAt(LocalDateTime.now().minusDays(1));
        row.setUpdatedAt(LocalDateTime.now().minusHours(2));
        when(sessionMapper.selectById(42L)).thenReturn(row);

        UpdateSessionRequest archiveReq = new UpdateSessionRequest();
        archiveReq.setArchived(true);
        ChatSessionVO archived = sessionService.updateSession(7L, 42L, archiveReq);

        assertThat(archived.isArchived()).isTrue();
        assertThat(archived.isPinned()).isFalse();
        assertThat(row.getIsArchived()).isEqualTo(1);
        assertThat(row.getIsPinned()).isEqualTo(0);

        UpdateSessionRequest restoreReq = new UpdateSessionRequest();
        restoreReq.setArchived(false);
        ChatSessionVO restored = sessionService.updateSession(7L, 42L, restoreReq);

        assertThat(restored.isArchived()).isFalse();
        assertThat(row.getIsArchived()).isEqualTo(0);
    }

    @Test
    void deleteSessionEnforcesOwnershipAndDeletesMessages() {
        ChatSession otherUsersSession = new ChatSession();
        otherUsersSession.setId(99L);
        otherUsersSession.setUserId(88L);
        when(sessionMapper.selectById(99L)).thenReturn(otherUsersSession);

        assertThatThrownBy(() -> sessionService.deleteSession(7L, 99L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        ChatSession ownSession = new ChatSession();
        ownSession.setId(100L);
        ownSession.setUserId(7L);
        when(sessionMapper.selectById(100L)).thenReturn(ownSession);

        sessionService.deleteSession(7L, 100L);
        verify(messageMapper).delete(any());
        verify(sessionMapper).deleteById(100L);
    }
}
