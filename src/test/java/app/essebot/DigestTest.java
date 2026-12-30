package app.essebot;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class DigestTest {
    private static Feeds.Item item(String title, String summary, String source, String url) {
        Feeds.Item x = new Feeds.Item();
        x.title = title;
        x.summary = summary;
        x.source = source;
        x.url = url;
        return x;
    }

    @Test public void materialLimitsItemsAndSummaryLength() {
        List<Feeds.Item> items = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            items.add(item("标题" + i, "很长的摘要".repeat(60), "来源", "https://example.org/" + i));
        }
        String material = Digest.material(items, 8);
        assertTrue(material.contains("1. [来源] 标题0"));
        assertTrue(material.contains("8. [来源] 标题7"));
        assertFalse(material.contains("标题8"));
        assertTrue(material.length() <= 2400);
        assertTrue(material.contains("…"));
    }

    @Test public void materialSkipsMissingTitlesAndHandlesNull() {
        List<Feeds.Item> items = new ArrayList<>();
        items.add(null);
        items.add(item(" ", "无标题", "来源", "https://example.org/empty"));
        items.add(item("有效标题", null, "来源", "https://example.org/ok"));
        String material = Digest.material(items, 8);
        assertEquals("1. [来源] 有效标题\n", material);
        assertEquals("", Digest.material(null, 8));
        assertEquals("", Digest.material(items, 0));
    }
}
