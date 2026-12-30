package app.essebot;
import org.junit.Test;
import static org.junit.Assert.*;
public class MainTest {
    @Test public void requirePublicHttpsSyntax() {
        assertTrue(Main.safe("https://example.org/feed?a=1"));
        for(String bad:new String[]{"http://example.com","https://","https://user@host/","javascript:alert(1)","https://foo bar"}) assertFalse(Main.safe(bad));
    }
}
