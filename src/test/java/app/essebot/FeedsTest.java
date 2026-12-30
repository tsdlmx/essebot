package app.essebot;

import org.junit.Test;
import java.util.*;
import java.io.IOException;
import static org.junit.Assert.*;

public class FeedsTest {
    private static final String BASE="https://example.org/feed";
    @Test public void rssCdataRelativeAndFilter() throws Exception {
        String xml="<rss><channel><item><title>新书 &amp; AI</title><link>/a#top</link>"
                +"<description><![CDATA[<p>读书&nbsp;笔记</p>]]></description></item>"
                +"<item><title>坏链接</title><link>javascript:alert(1)</link></item></channel></rss>";
        List<Feeds.Item> result=Feeds.parse(xml,BASE,"读物");
        assertEquals(1,result.size());
        Feeds.Item x=result.get(0);
        assertEquals("新书 & AI",x.title);
        assertEquals("读书 笔记",x.summary);
        assertEquals("https://example.org/a",x.url);
        assertEquals("读物",x.source);
        assertTrue(Feeds.matches(x,"电影，ai"));
        assertTrue(Feeds.matches(x,"读书"));
        assertTrue(Feeds.matches(x,"  "));
        assertFalse(Feeds.matches(x,"音乐"));
    }
    @Test public void atomAlternateAndDedup() throws Exception {
        String entry="<entry><title>标题</title><link rel='self' href='/xml'/>"
                +"<link href='/post'/><summary>摘录</summary></entry>";
        List<Feeds.Item> result=Feeds.parse("<feed xmlns='http://www.w3.org/2005/Atom'>"+entry+entry+"</feed>",BASE,"A");
        assertEquals(1,result.size());
        assertEquals("https://example.org/post",result.get(0).url);
        assertEquals("摘录",result.get(0).summary);
    }
    @Test public void rejectDoctypeAndNonFeed() {
        for(String xml:new String[]{"<!DOCTYPE rss><rss/>","<html/>","<rss>"}) {
            assertThrows(IOException.class,()->Feeds.parse(xml,BASE,"A"));
        }
    }
    @Test public void rejectUnsafeUrls() {
        for(String link:new String[]{"file:///etc/passwd","http://example.org/feed","https://u:p@example.org/","https://127.0.0.1/","https://localhost/","https://192.168.1.2/"}) assertFalse(link,Feeds.safe(link));
        assertTrue(Feeds.safe(BASE));
    }
}
