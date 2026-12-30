package app.essebot;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class ModelClientTest {
    @Test public void openAiBodyIncludesSystemAndHistory() throws Exception {
        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "user").put("content", "你好"));
        JSONObject body = new JSONObject(ModelClient.buildBody(ModelClient.OPENAI, "deepseek-chat", "sys", messages, 1600));
        assertEquals("deepseek-chat", body.getString("model"));
        assertFalse(body.getBoolean("stream"));
        JSONArray out = body.getJSONArray("messages");
        assertEquals(2, out.length());
        assertEquals("system", out.getJSONObject(0).getString("role"));
        assertEquals("user", out.getJSONObject(1).getString("role"));
    }

    @Test public void anthropicBodyMovesSystemAndDropsSystemMessage() throws Exception {
        JSONArray messages = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", "ignore"))
                .put(new JSONObject().put("role", "user").put("content", "hi"));
        JSONObject body = new JSONObject(ModelClient.buildBody(ModelClient.ANTHROPIC, "claude", "sys", messages, 520));
        assertEquals("sys", body.getString("system"));
        assertEquals(520, body.getInt("max_tokens"));
        assertEquals(1, body.getJSONArray("messages").length());
        assertEquals("user", body.getJSONArray("messages").getJSONObject(0).getString("role"));
    }

    @Test public void parsesBothResponseShapes() throws Exception {
        assertEquals("answer", ModelClient.parseResponse(ModelClient.OPENAI,
                "{\"choices\":[{\"message\":{\"content\":\"answer\"}}]}"));
        assertEquals("hello world", ModelClient.parseResponse(ModelClient.ANTHROPIC,
                "{\"content\":[{\"type\":\"text\",\"text\":\"hello \"},{\"type\":\"text\",\"text\":\"world\"}]}"));
        assertThrows(Exception.class, () -> ModelClient.parseResponse(ModelClient.OPENAI, "{\"choices\":[]}"));
    }

    @Test public void normalizesEndpoints() throws Exception {
        assertEquals("https://example.com/v1/chat/completions",
                ModelClient.endpoint("https://example.com/v1/chat/completions/", ModelClient.OPENAI));
        assertEquals("https://example.com/v1/chat/completions",
                ModelClient.endpoint("https://example.com/v1", ModelClient.OPENAI));
        assertEquals("https://example.com/v1/messages",
                ModelClient.endpoint("https://example.com/v1", ModelClient.ANTHROPIC));
        assertEquals("https://example.com/v1/messages",
                ModelClient.endpoint("https://example.com/v1/messages", ModelClient.ANTHROPIC));
        assertThrows(IllegalArgumentException.class, () -> ModelClient.endpoint("http://example.com", ModelClient.OPENAI));
    }
}
