package app.essebot;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import javax.xml.parsers.SAXParserFactory;
import org.json.*;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Blocking refresh is for a worker thread; all other methods are local. */
public final class Feeds {
    private Feeds() {}
    public static class Item {
        public String title="", summary="", url="", source="";
    }
    private static final int MAX_BYTES=1_500_000, MAX_ITEMS=100;
    private static final Object CACHE=new Object();
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("essebot_feeds",Context.MODE_PRIVATE);
    }
    private static JSONArray array(SharedPreferences p,String key) {
        try { return new JSONArray(p.getString(key,"[]")); }
        catch(JSONException bad){ return new JSONArray(); }
    }
    public static Map<String,String> sources(Context c) {
        SharedPreferences p=prefs(c);
        Map<String,String> result=new LinkedHashMap<>();
        if(!p.contains("sources")) {
            result.put("少数派","https://sspai.com/feed");
            result.put("奇客资讯","https://www.solidot.org/index.rss");
            result.put("IT之家","https://www.ithome.com/rss/");
        } else {
            JSONArray rows=array(p,"sources");
            for(int i=0;i<rows.length();i++) {
                JSONArray row=rows.optJSONArray(i);
                if(row!=null && safe(row.optString(1))) result.put(row.optString(0),row.optString(1));
            }
        }
        return result;
    }
    public static void saveSources(Context c,Map<String,String> sources) {
        JSONArray rows=new JSONArray();
        Set<String> names=new HashSet<>();
        for(Map.Entry<String,String> e:sources.entrySet()) {
            String name=e.getKey()==null?"":e.getKey().trim();
            String url=e.getValue()==null?"":e.getValue().trim();
            if(name.isEmpty() || name.length()>80 || !names.add(name)) throw new IllegalArgumentException("订阅名称不能为空、重复或超过80字");
            if(!safe(url)) throw new IllegalArgumentException(name+"：请填写有效的公网 HTTPS 订阅地址");
            rows.put(new JSONArray().put(name).put(url));
        }
        synchronized(CACHE){
            SharedPreferences.Editor edit=prefs(c).edit();
            if(!sources(c).equals(sources)) edit.remove("items").remove("warning");
            edit.putString("sources",rows.toString()).apply();
        }
    }
    public static String keywords(Context c){ return prefs(c).getString("keywords",""); }
    public static void keywords(Context c,String csv){
        prefs(c).edit().putString("keywords",cut(csv==null?"":csv.trim(),1024)).apply();
    }
    static boolean matches(Item item,String csv){
        String text=(item.title+" "+item.summary).toLowerCase(Locale.ROOT);
        boolean empty=true;
        for(String term:csv.toLowerCase(Locale.ROOT).split("[,，;；、\\r\\n]+")) {
            term=term.trim();
            if(term.isEmpty()) continue;
            empty=false;
            if(text.contains(term)) return true;
        }
        return empty;
    }
    private static List<Item> cached(Context c){
        List<Item> list=new ArrayList<>();
        JSONArray rows=array(prefs(c),"items");
        for(int i=0;i<rows.length() && i<MAX_ITEMS;i++) {
            JSONArray row=rows.optJSONArray(i);
            if(row==null || !safe(row.optString(2))) continue;
            Item item=new Item();
            item.title=row.optString(0); item.summary=row.optString(1);
            item.url=row.optString(2); item.source=row.optString(3);
            list.add(item);
        }
        return list;
    }
    public static List<Item> items(Context c){
        String filter=keywords(c);
        List<Item> list=cached(c);
        list.removeIf(x->!matches(x,filter));
        return list;
    }
    public static int refresh(Context c) throws Exception {
        Map<String,String> snapshot=sources(c);
        if(snapshot.isEmpty()) return 0;
        ExecutorService pool=Executors.newFixedThreadPool(Math.min(3,snapshot.size()));
        List<Callable<List<Item>>> jobs=new ArrayList<>();
        for(Map.Entry<String,String> e:snapshot.entrySet()) jobs.add(()->fetch(e.getValue(),e.getKey()));
        List<List<Item>> batches=new ArrayList<>();
        List<String> errors=new ArrayList<>();
        try {
            Iterator<String> names=snapshot.keySet().iterator();
            for(Future<List<Item>> f:pool.invokeAll(jobs,40,TimeUnit.SECONDS)) {
                String name=names.next();
                try { batches.add(f.get()); }
                catch(CancellationException ex){errors.add(name+"：刷新超时");}
                catch(ExecutionException ex){
                    Throwable t=ex.getCause();
                    String message=t instanceof SocketTimeoutException?"网络超时":t instanceof UnknownHostException?"域名解析失败":
                            t instanceof javax.net.ssl.SSLException?"证书或加密连接异常":t instanceof FeedError?t.getMessage():"连接失败，请检查网络和地址";
                    errors.add(name+"："+message);
                }
            }
        } finally { pool.shutdownNow(); }
        if(batches.isEmpty()) throw new IOException(String.join("；",errors));
        synchronized(CACHE){
            if(!sources(c).equals(snapshot)) return 0;
            List<Item> old=cached(c);
            LinkedHashMap<String,Item> combined=new LinkedHashMap<>();
            int depth=Math.min(25,Math.max(1,MAX_ITEMS/batches.size()));
            for(int i=0;i<depth;i++) for(List<Item> batch:batches)
                if(i<batch.size() && combined.size()<MAX_ITEMS) combined.putIfAbsent(batch.get(i).url,batch.get(i));
            Set<String> seen=new HashSet<>();
            for(Item item:old) seen.add(item.url);
            String filter=keywords(c);
            int added=0;
            for(Item item:combined.values()) if(!seen.contains(item.url) && matches(item,filter)) added++;
            for(Item item:old) if(combined.size()<MAX_ITEMS) combined.putIfAbsent(item.url,item);
            JSONArray rows=new JSONArray();
            for(Item x:combined.values()) rows.put(new JSONArray().put(x.title).put(x.summary).put(x.url).put(x.source));
            prefs(c).edit().putString("items",rows.toString()).putString("warning",String.join("；",errors)).apply();
            return added;
        }
    }
    public static String warning(Context c){return prefs(c).getString("warning","");}
    private static final class FeedError extends IOException { FeedError(String s){super(s);} }
    static boolean safe(String raw){
        if(raw==null || raw.length()>2048 || raw.indexOf('\\')>=0) return false;
        try {
            URI u=new URI(raw);
            String host=u.getHost();
            if(!"https".equalsIgnoreCase(u.getScheme()) || u.getRawUserInfo()!=null || host==null || u.getPort()>65535 || u.getPort()==0) return false;
            host=host.toLowerCase(Locale.ROOT);
            return host.matches("[a-z0-9.-]+\\.[a-z][a-z0-9-]+") && !host.endsWith(".local") && !host.endsWith(".localhost");
        } catch(URISyntaxException bad){return false;}
    }
    private static List<Item> fetch(String raw,String name) throws Exception {
        for(int hop=0;hop<4;hop++) {
            if(Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if(!safe(raw)) throw new FeedError("不安全的订阅地址");
            URL url=new URL(raw);
            for(InetAddress ip:InetAddress.getAllByName(url.getHost())) {
                byte[] b=ip.getAddress();
                if(ip.isLoopbackAddress() || ip.isAnyLocalAddress() || ip.isLinkLocalAddress() || ip.isSiteLocalAddress() || ip.isMulticastAddress()
                        || (b.length==16 && (b[0]&254)==252) || (b.length==4 && b[0]==100 && (b[1]&192)==64)) throw new FeedError("不允许访问本地地址");
            }
            HttpURLConnection conn=(HttpURLConnection)url.openConnection();
            try {
                conn.setInstanceFollowRedirects(false); conn.setConnectTimeout(6000); conn.setReadTimeout(7000);
                conn.setRequestProperty("User-Agent","essebot/1.0 RSS Reader");
                int status=conn.getResponseCode();
                if(status>=300 && status<400 && conn.getHeaderField("Location")!=null){
                    raw=new URL(url,conn.getHeaderField("Location")).toString(); continue;
                }
                if(status!=200) throw new FeedError("HTTP "+status);
                try(InputStream in=conn.getInputStream(); ByteArrayOutputStream data=new ByteArrayOutputStream()) {
                    byte[] buf=new byte[8192]; int n;
                    while((n=in.read(buf))!=-1){
                        if(Thread.currentThread().isInterrupted()) throw new InterruptedException();
                        if(data.size()+n>MAX_BYTES) throw new FeedError("订阅内容过大");
                        data.write(buf,0,n);
                    }
                    return parse(data.toString("UTF-8"),raw,name);
                }
            } finally {conn.disconnect();}
        }
        throw new FeedError("重定向次数过多");
    }
    private static String cut(String s,int length){
        if(s.length()<=length) return s;
        return s.substring(0,Character.isHighSurrogate(s.charAt(length-1))?length-1:length);
    }
    private static final Pattern TAG=Pattern.compile("<[^<>]{0,1024}>");
    private static String clean(String s,int limit){
        return cut(TAG.matcher(s).replaceAll(" ").replace("&nbsp;"," ").replace("&amp;","&").replace("&quot;","\"").replace("&#39;","'").replaceAll("[\\s\\p{Z}\\p{Cc}]+"," ").trim(),limit);
    }
    static List<Item> parse(String xml,String base,String source) throws IOException {
        if(xml.length()>MAX_BYTES || xml.contains("<!DOCTYPE") || xml.contains("<!ENTITY")) throw new FeedError("不支持的 XML 声明或内容过大");
        ReaderHandler reader=new ReaderHandler(base,source);
        try {
            SAXParserFactory factory=SAXParserFactory.newInstance(); factory.setNamespaceAware(true);
            if(xml.startsWith("\uFEFF")) xml=xml.substring(1);
            factory.newSAXParser().parse(new InputSource(new StringReader(xml)),reader);
        } catch(Exception bad){throw new FeedError("无法解析，请检查是否为 UTF-8 RSS 或 Atom 地址");}
        return new ArrayList<>(reader.result.values());
    }
    private static final class ReaderHandler extends DefaultHandler {
        final Map<String,Item> result=new LinkedHashMap<>();
        final String base,source;
        final StringBuilder text=new StringBuilder();
        Item item;
        int depth,level;
        ReaderHandler(String base,String source){this.base=base;this.source=source;}
        @Override public InputSource resolveEntity(String p,String s) throws SAXException {throw new SAXException();}
        @Override public void startElement(String uri,String local,String q,Attributes a) throws SAXException {
            depth++;
            if(depth>48 || (depth==1 && !Arrays.asList("rss","feed","RDF").contains(local))) throw new SAXException();
            if(item==null && (local.equals("item") || local.equals("entry")) && result.size()<100){
                item=new Item(); level=depth; item.source=source;
            } else if(item!=null && depth==level+1){
                text.setLength(0);
                if(local.equals("link") && (a.getValue("rel")==null || "alternate".equals(a.getValue("rel")))) link(a.getValue("href"));
            }
        }
        private void link(String s){
            if(s==null || s.trim().isEmpty() || !item.url.isEmpty()) return;
            try {
                String address=new URI(base).resolve(s.trim()).toString().split("#",2)[0];
                if(safe(address)) item.url=address;
            } catch(IllegalArgumentException | URISyntaxException ignored) { }
        }
        @Override public void characters(char[] c,int off,int len){
            if(item!=null && depth>level && text.length()<4096) text.append(c,off,Math.min(len,4096-text.length()));
        }
        @Override public void endElement(String uri,String local,String q){
            if(item!=null && depth==level+1){
                String s=text.toString();
                switch(local){
                    case "title": item.title=clean(s,150); break;
                    case "description": case "summary": item.summary=clean(s,420); break;
                    case "content": case "encoded": if(item.summary.isEmpty()) item.summary=clean(s,420); break;
                    case "link": link(s); break;
                }
            } else if(item!=null && depth==level){
                if(!item.title.isEmpty() && !item.url.isEmpty()) result.putIfAbsent(item.url,item);
                item=null;
            }
            depth--;
        }
    }
}
