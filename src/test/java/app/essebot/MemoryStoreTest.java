package app.essebot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class MemoryStoreTest {
    private static final long DAY = 24L * 60L * 60L * 1000L;

    private static MemoryStore.Fact fact(String id, String text, int importance, long at) {
        MemoryStore.Fact f = new MemoryStore.Fact();
        f.id = id;
        f.text = text;
        f.importance = importance;
        f.kind = "其他";
        f.source = "测试";
        f.createdAt = at;
        f.updatedAt = at;
        f.lastUsedAt = at;
        return f;
    }

    @Test public void similarityMergesNearParaphrasesButNotOpposites() {
        assertTrue(MemoryStore.similarity("用户喜欢喝美式咖啡", "用户爱喝美式咖啡")
                >= MemoryStore.DEDUP_THRESHOLD);
        assertTrue(MemoryStore.similarity("用户喜欢猫", "用户喜欢狗") < MemoryStore.DEDUP_THRESHOLD);
        assertFalse(MemoryStore.safeToMerge("用户喜欢喝咖啡", "用户不喜欢喝咖啡"));
        assertFalse(MemoryStore.safeToMerge("用户每天喝2杯咖啡", "用户每天喝3杯咖啡"));
    }

    @Test public void duplicateFindRespectsNegationAndNumbers() {
        List<MemoryStore.Fact> facts = new ArrayList<>();
        facts.add(fact("f1", "用户喜欢喝美式咖啡", 1, 1000L));
        assertEquals(0, MemoryStore.findDuplicate(facts, "用户爱喝美式咖啡"));
        assertEquals(-1, MemoryStore.findDuplicate(facts, "用户不喜欢喝美式咖啡"));

        List<MemoryStore.Fact> numbers = new ArrayList<>();
        numbers.add(fact("f2", "用户每天喝2杯咖啡", 1, 1000L));
        assertEquals(-1, MemoryStore.findDuplicate(numbers, "用户每天喝3杯咖啡"));
    }

    @Test public void mergeLogsAddUpdateSummaryAndIgnoreWhenFull() {
        MemoryStore.StoreData d = new MemoryStore.StoreData();
        MemoryStore.Extraction first = new MemoryStore.Extraction();
        first.parsed = true;
        first.summary = "第一版摘要";
        MemoryStore.Fact a = fact("n1", "用户喜欢喝美式咖啡", 1, 0);
        first.facts.add(a);
        assertEquals(1, MemoryStore.mergeData(d, first, 1000L));
        assertEquals(1, d.facts.size());
        assertEquals("第一版摘要", d.summary);
        assertEquals("新增", d.logs.get(0).action);
        assertTrue(d.logs.get(0).detail.contains("从对话提取"));

        MemoryStore.Extraction second = new MemoryStore.Extraction();
        second.parsed = true;
        second.summary = "第二版摘要";
        MemoryStore.Fact b = fact("n2", "用户爱喝美式咖啡", 2, 0);
        second.facts.add(b);
        assertEquals(0, MemoryStore.mergeData(d, second, 2000L));
        assertEquals(1, d.facts.size());
        assertEquals(2, d.facts.get(0).importance);
        assertEquals("用户喜欢喝美式咖啡", d.facts.get(0).text);
        assertEquals("第二版摘要", d.summary);
        boolean hasUpdate = false, hasSummary = false;
        for (MemoryStore.LogEntry le : d.logs) {
            if ("更新".equals(le.action) && le.detail.contains("相似")) hasUpdate = true;
            if ("摘要".equals(le.action)) hasSummary = true;
        }
        assertTrue(hasUpdate);
        assertTrue(hasSummary);

        MemoryStore.StoreData full = new MemoryStore.StoreData();
        for (int i = 0; i < MemoryStore.MAX_FACTS; i++) {
            full.facts.add(fact("full" + i, "用户不同的独特记忆编号" + i + "测试", 0, 1000L));
        }
        MemoryStore.Extraction extra = new MemoryStore.Extraction();
        extra.parsed = true;
        extra.facts.add(fact("x", "用户喜欢在周末去爬山", 1, 0));
        assertEquals(0, MemoryStore.mergeData(full, extra, 3000L));
        assertEquals(MemoryStore.MAX_FACTS, full.facts.size());
        assertEquals("忽略", full.logs.get(full.logs.size() - 1).action);
        assertTrue(full.logs.get(full.logs.size() - 1).detail.contains("已满"));
    }

    @Test public void staleFactsFoldIntoSummaryAndCoreStays() {
        long now = 100L * DAY;
        MemoryStore.StoreData d = new MemoryStore.StoreData();
        d.summary = "最近摘要";
        d.facts.add(fact("old0", "用户以前喜欢收集邮票", 0, now - 20 * DAY));
        d.facts.add(fact("old1", "用户曾计划学习法语", 1, now - 40 * DAY));
        d.facts.add(fact("core", "用户的名字是小明", 2, now - 100 * DAY));
        d.facts.add(fact("recent", "用户最近开始跑步", 0, now - 2 * DAY));
        assertTrue(MemoryStore.foldStaleFacts(d, now));
        assertEquals(2, d.facts.size());
        for (MemoryStore.Fact f : d.facts) {
            assertTrue("core".equals(f.id) || "recent".equals(f.id));
        }
        assertTrue(d.summary.contains("旧事："));
        assertTrue(d.summary.contains("邮票"));
        assertTrue(d.summary.contains("法语"));
        assertTrue(d.summary.contains("最近摘要"));
        int foldedLogs = 0;
        for (MemoryStore.LogEntry le : d.logs) {
            if ("折叠".equals(le.action)) foldedLogs++;
        }
        assertEquals(2, foldedLogs);
    }

    @Test public void existingNearDuplicateFactsAreAutoMergedWithLog() {
        MemoryStore.StoreData d = new MemoryStore.StoreData();
        d.facts.add(fact("a", "用户喜欢喝美式咖啡", 1, 1000L));
        d.facts.add(fact("b", "用户爱喝美式咖啡", 0, 2000L));
        assertTrue(MemoryStore.mergeSimilarFacts(d));
        assertEquals(1, d.facts.size());
        assertEquals(1, d.facts.get(0).importance);
        assertEquals("用户喜欢喝美式咖啡", d.facts.get(0).text);
        assertEquals("合并", d.logs.get(0).action);
        assertTrue(d.logs.get(0).detail.contains("相似"));
    }

    @Test public void dataRoundTripKeepsLastUsedAndLogs() {
        MemoryStore.StoreData d = new MemoryStore.StoreData();
        d.summary = "摘要";
        d.profile = "画像";
        d.facts.add(fact("f1", "用户喜欢喝美式咖啡", 1, 5000L));
        d.facts.get(0).lastUsedAt = 7777L;
        MemoryStore.log(d, "新增", "用户喜欢喝美式咖啡", "从对话提取");
        MemoryStore.StoreData back = MemoryStore.parseData(MemoryStore.dataJson(d));
        assertEquals("摘要", back.summary);
        assertEquals("画像", back.profile);
        assertEquals(1, back.facts.size());
        assertEquals(7777L, back.facts.get(0).lastUsedAt);
        assertEquals(1, back.logs.size());
        assertEquals("新增", back.logs.get(0).action);
        assertNotNull(back.logs.get(0).detail);
    }

    @Test public void contextTracksOnlyFactsThatFit() {
        List<MemoryStore.Fact> facts = new ArrayList<>();
        facts.add(fact("f1", "用户喜欢喝美式咖啡", 1, 1000L));
        facts.add(fact("f2", "用户喜欢在周末去爬山", 0, 2000L));
        MemoryStore.BuiltContext built = MemoryStore.buildContextTracked(facts, "", "", 1600);
        assertEquals(2, built.usedIds.size());
        assertTrue(built.text.contains("美式咖啡"));
        assertTrue(built.text.contains("爬山"));
        MemoryStore.BuiltContext tiny = MemoryStore.buildContextTracked(facts, "", "", 1);
        assertTrue(tiny.usedIds.isEmpty());
    }
}
