package app.essebot;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/** LLM-driven memory extraction and profile compilation. Always runs off the main thread. */
final class MemoryEngine {
    private MemoryEngine() {}

    private static String friendly(Throwable e) {
        if (e == null) return "未知错误";
        if (e instanceof ModelClient.ModelError || e instanceof IllegalArgumentException) {
            return e.getMessage() == null ? "请求失败" : e.getMessage();
        }
        String msg = e.getMessage() == null ? "" : e.getMessage();
        String low = msg.toLowerCase(Locale.ROOT);
        if (low.contains("timeout") || low.contains("timed out")) return "请求超时，请检查网络后重试。";
        if (low.contains("unknownhost") || low.contains("unable to resolve") || low.contains("failed to connect")) {
            return "无法连接服务器，请检查网络和接口地址。";
        }
        if (low.contains("ssl") || low.contains("certpath") || low.contains("handshake")) {
            return "HTTPS 证书校验失败。";
        }
        return "请求失败，请检查网络、接口地址和模型名称。";
    }

    private static JSONArray recent(JSONArray history, int max) {
        JSONArray out = new JSONArray();
        if (history == null) return out;
        int start = Math.max(0, history.length() - max);
        for (int i = start; i < history.length(); i++) {
            JSONObject m = history.optJSONObject(i);
            if (m != null) out.put(m);
        }
        return out;
    }

    private static String transcript(JSONArray messages) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            String role = m.optString("role", "");
            if (!"user".equals(role) && !"assistant".equals(role)) continue;
            String content = m.optString("content", "").trim();
            if (content.isEmpty()) continue;
            if (content.length() > 500) content = content.substring(0, 500) + "…";
            sb.append("user".equals(role) ? "用户：" : "essebot：").append(content).append("\n");
            if (sb.length() > 4500) break;
        }
        return sb.toString().trim();
    }

    static MemoryStore.Extraction extract(Context c, JSONArray history) throws Exception {
        if (!ModelClient.configured(c)) throw new ModelClient.ModelError("尚未配置模型。");
        String convo = transcript(recent(history, 8));
        if (convo.isEmpty()) throw new IllegalArgumentException("没有可整理的对话");
        String oldSummary = MemoryStore.summary(c);
        List<MemoryStore.Fact> existing = MemoryStore.facts(c);
        StringBuilder known = new StringBuilder();
        for (int i = 0; i < existing.size() && i < 60; i++) {
            MemoryStore.Fact f = existing.get(i);
            if (f != null && f.text != null && !f.text.trim().isEmpty()) {
                known.append("- ").append(f.text.trim()).append("\n");
                if (known.length() >= 2200) break;
            }
        }
        String system = "你是「essebot」的记忆整理员。阅读最近对话，只提取关于用户的稳定、未来有用的事实："
                + "偏好、习惯、身份、关系、长期计划。不要提取临时闲聊、模型自己的话、猜测或敏感隐私（密码、证件号、银行卡）。"
                + "不要记录一次性的操作或过程（例如“用户保存了一条笔记”“用户测试了某个功能”）。"
                + "用第三人称、简短陈述（每条不超过40字，例如：用户喜欢喝美式咖啡）。"
                + "必须先把候选事实与下方「已有事实」对照：已有事实已经表达的内容不要重复输出，"
                + "只输出真正新增的信息，或与旧事实冲突时更新后的完整表述（不要输出“改为……”这类相对句）。"
                + "只输出严格 JSON，不要 Markdown、不要解释："
                + "{\"summary\":\"150字以内的滚动摘要（结合旧摘要与最近对话，概括用户近况与当前话题）\","
                + "\"facts\":[{\"text\":\"事实\",\"importance\":0,\"kind\":\"其他\"}]}。"
                + "importance：0=一般，1=重要，2=核心（身份、长期偏好、重要关系、长期目标）。"
                + "kind 取：偏好、习惯、关系、计划、身份、其他。facts 没有就输出 []，最多 4 条。"
                + "如果旧摘要中有以「旧事：」开头的已折叠记忆，不要丢弃；可合并压缩后保留在新的 summary 里。";
        String user = "已有事实：\n" + (known.length() == 0 ? "（无）\n" : known.toString())
                + "旧摘要：" + (oldSummary == null || oldSummary.isEmpty() ? "（无）" : oldSummary)
                + "\n最近对话：\n" + convo;
        JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "user").put("content", user));
        String raw = ModelClient.complete(c, system, msgs, 3000);
        return MemoryStore.parseExtraction(raw);
    }

    /** Extracts facts, merges them, and compiles the profile when enough new material accumulated. */
    static synchronized void afterReply(Context c, JSONArray history) {
        Context app = c.getApplicationContext();
        boolean ok = true;
        String error = "";
        try {
            MemoryStore.Extraction ex = extract(app, history);
            if (!ex.parsed) {
                ok = false;
                error = "模型没有返回可解析的记忆 JSON。";
            } else {
                MemoryStore.merge(app, ex);
                // Local maintenance: approximate merge and stale-fact folding, with logs.
                MemoryStore.maintain(app);
            }
        } catch (Exception e) {
            ok = false;
            error = friendly(e);
        }
        if (ok) {
            try {
                if (MemoryStore.needsCompile(app)) compileProfile(app);
            } catch (Exception e) {
                ok = false;
                error = "画像更新失败：" + friendly(e);
            }
        }
        MemoryStore.markStatus(app, ok, error);
    }

    static synchronized String compileProfile(Context c) throws Exception {
        Context app = c.getApplicationContext();
        if (!ModelClient.configured(app)) throw new ModelClient.ModelError("尚未配置模型。");
        List<MemoryStore.Fact> facts = MemoryStore.facts(app);
        String summary = MemoryStore.summary(app);
        if (facts.isEmpty() && (summary == null || summary.isEmpty())) {
            throw new IllegalArgumentException("先添加事实或聊几句，再整理画像");
        }
        StringBuilder material = new StringBuilder();
        for (int i = 0; i < facts.size() && i < 30; i++) {
            MemoryStore.Fact f = facts.get(i);
            String tag = f.importance >= 2 ? "[核心] " : f.importance == 1 ? "[重要] " : "[一般] ";
            material.append("- ").append(tag).append(f.text).append("（").append(f.kind).append("）\n");
        }
        String system = "你是「essebot」的记忆整理员。根据用户的长期事实与近期摘要，写一份给个人助理看的用户画像。"
                + "第三人称，300字以内，只保留稳定、有助理解用户的事实、偏好、关系、目标与沟通注意点。"
                + "不要推测、不要编造、不要逐条罗列事实。只输出画像正文，不要标题，不要 Markdown。";
        String user = "【事实】\n" + material + "\n【近期摘要】\n" + (summary == null || summary.isEmpty() ? "（无）" : summary);
        JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "user").put("content", user));
        String profile = ModelClient.complete(app, system, msgs, 2500)
                .replaceAll("^[\"'“”]+|[\"'“”]+$", "").trim();
        if (profile.isEmpty()) throw new IllegalStateException("empty");
        if (profile.length() > MemoryStore.MAX_PROFILE_CHARS) profile = profile.substring(0, MemoryStore.MAX_PROFILE_CHARS);
        MemoryStore.saveProfile(app, profile);
        return profile;
    }

    static String errorMessage(Throwable e) {
        return friendly(e);
    }
}
