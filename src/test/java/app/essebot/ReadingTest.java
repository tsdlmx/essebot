package app.essebot;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class ReadingTest {
    private static Feeds.Item item(String title, String summary, String source, String url) {
        Feeds.Item x = new Feeds.Item();
        x.title = title;
        x.summary = summary;
        x.source = source;
        x.url = url;
        return x;
    }

    @Test public void rankingPrefersUnreadAndPositiveSources() {
        Feeds.Item read = item("已读", "", "C", "https://example.org/c");
        Feeds.Item plain = item("普通", "", "B", "https://example.org/b");
        Feeds.Item liked = item("喜欢", "", "A", "https://example.org/a");
        Set<String> readSet = new HashSet<>(Collections.singletonList(read.url));
        Map<String, Integer> weights = Collections.singletonMap("A", 5);
        List<Feeds.Item> ranked = Reading.rank(Arrays.asList(read, plain, liked), "", readSet, weights);
        assertEquals(liked.url, ranked.get(0).url);
        assertEquals(read.url, ranked.get(2).url);
    }

    @Test public void keywordMatchesBoostAndNegativeWeightLowers() {
        Feeds.Item movie = item("电影评论", "关于人工智能", "A", "https://example.org/movie");
        assertEquals(28, Reading.score(movie, "电影", new HashSet<>(), new HashMap<>()));
        assertEquals(36, Reading.score(movie, "电影,人工智能", new HashSet<>(), new HashMap<>()));
        assertEquals(-2, Reading.score(movie, "电影", new HashSet<>(), Collections.singletonMap("A", -5)));
        assertEquals(0, Reading.score(movie, "", new HashSet<>(Collections.singletonList(movie.url)), new HashMap<>()));
    }
}
