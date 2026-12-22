package com.lshell.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lshell.dto.AiDtos.ChatRequest;
import com.lshell.dto.AiDtos.ChatTurnDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AiDtosCompatibilityTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void readsLegacyChatTurnAndRequestWithoutTargetMetadata() throws Exception {
        ChatTurnDto turn = mapper.readValue("""
                {"role":"user","content":"检查磁盘","toolCalls":null,
                 "toolCallId":null,"toolName":null,"error":null}
                """, ChatTurnDto.class);
        assertEquals("user", turn.role());
        assertEquals("检查磁盘", turn.content());
        assertNull(turn.target());
        assertNull(turn.sessionId());
        assertNull(turn.connectionId());

        ChatRequest request = mapper.readValue("""
                {"sessionId":"s1","messages":[],"context":null}
                """, ChatRequest.class);
        assertEquals("s1", request.sessionId());
        assertNull(request.connectionId());
        assertNull(request.connectionName());
        assertEquals(List.of(), request.messages());
    }
}
