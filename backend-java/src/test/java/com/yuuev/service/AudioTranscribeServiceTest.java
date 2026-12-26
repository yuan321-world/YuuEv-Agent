package com.yuuev.service;

import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.vo.AudioTranscribeVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTranscribeServiceTest {

    @Mock
    private PythonEngineClient pythonEngineClient;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private AudioTranscribeService audioTranscribeService;

    @BeforeEach
    void setUp() {
        audioTranscribeService = new AudioTranscribeService(pythonEngineClient, redisTemplate);
    }

    @Test
    void rejectsEmptyAudioFile() {
        MockMultipartFile empty = new MockMultipartFile("file", "voice.webm", "audio/webm", new byte[0]);
        BizException ex = assertThrows(
                BizException.class,
                () -> audioTranscribeService.transcribe(1L, "127.0.0.1", empty, "auto")
        );
        assertEquals(ErrorCode.BAD_REQUEST, ex.getErrorCode());
    }

    @Test
    void rejectsUnsupportedFileFormat() {
        MockMultipartFile bad = new MockMultipartFile("file", "notes.txt", "text/plain", "hello".getBytes());
        BizException ex = assertThrows(
                BizException.class,
                () -> audioTranscribeService.transcribe(1L, "127.0.0.1", bad, "auto")
        );
        assertEquals(ErrorCode.BAD_REQUEST, ex.getErrorCode());
    }

    @Test
    void enforcesGuestDailyRateLimit() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(801L);

        MockMultipartFile audio = new MockMultipartFile("file", "voice.webm", "audio/webm", new byte[]{1, 2, 3, 4});
        BizException ex = assertThrows(
                BizException.class,
                () -> audioTranscribeService.transcribe(null, "127.0.0.1", audio, "auto")
        );
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, ex.getErrorCode());
    }

    @Test
    void delegatesValidAudioToPythonEngine() {
        MockMultipartFile audio = new MockMultipartFile("file", "voice.webm", "audio/webm", new byte[]{1, 2, 3, 4});
        when(pythonEngineClient.transcribeAudio(any(byte[].class), eq("voice.webm"), eq("audio/webm"), eq("auto")))
                .thenReturn(new PythonEngineClient.PythonAudioTranscribeResponse(
                        "明天南京天气怎么样？",
                        "auto",
                        2400,
                        310,
                        "sense-voice-int8"
                ));

        AudioTranscribeVO result = audioTranscribeService.transcribe(7L, "127.0.0.1", audio, "auto");
        assertEquals("明天南京天气怎么样？", result.getText());
        assertEquals(2400, result.getDurationMs());
        assertEquals("sense-voice-int8", result.getEngine());
        verify(pythonEngineClient).transcribeAudio(any(byte[].class), eq("voice.webm"), eq("audio/webm"), eq("auto"));
    }
}
