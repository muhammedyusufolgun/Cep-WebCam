package tr.olgun.cepwebcam;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

final class StreamServer implements Closeable {
    private final ServerSocket server;
    private final String key, code;
    private int failedCodes;
    private long codeLockedUntil;
    private final Set<Socket> sockets=Collections.synchronizedSet(new HashSet<>());
    private final ThreadPoolExecutor pool=new ThreadPoolExecutor(0,8,20,TimeUnit.SECONDS,new SynchronousQueue<>());
    private final Object frameLock=new Object();
    private final AtomicInteger viewers=new AtomicInteger();
    private volatile boolean closed;
    private byte[] frame;
    private long seq;
    static final byte[] CRLF="\r\n".getBytes(StandardCharsets.US_ASCII);
    StreamServer(InetAddress ip) throws IOException{
        SecureRandom rng=new SecureRandom(); byte[] raw=new byte[16]; rng.nextBytes(raw);
        code=String.format(Locale.US,"%08d",rng.nextInt(100000000));
        StringBuilder b=new StringBuilder();
        for(byte n:raw) b.append(String.format(Locale.US,"%02x",n&255));
        key=b.toString();
        server=new ServerSocket();
        try{
            server.setReuseAddress(true);
            try{server.bind(new InetSocketAddress(ip,8080),8);}
            catch(BindException e){server.bind(new InetSocketAddress(ip,0),8);}
        }catch(IOException e){server.close();throw e;}
        Thread thread=new Thread(this::accept,"webcam-http");thread.setDaemon(true);thread.start();
    }
    String baseUrl(){return "http://"+server.getInetAddress().getHostAddress()+":"+server.getLocalPort()+"/";}
    String url(){return baseUrl()+key+"/";}
    String code(){return code;}
    int count(){return viewers.get();}
    void publish(byte[] jpeg){synchronized(frameLock){if(!closed){frame=jpeg;seq++;frameLock.notifyAll();}}}
    private void accept(){
        while(!closed){
            try{
                Socket s=server.accept();
                synchronized(sockets){
                    if(closed){s.close();break;}
                    sockets.add(s);
                }
                try{pool.execute(()->handle(s));}catch(RejectedExecutionException ex){sockets.remove(s);s.close();}
            }catch(IOException e){if(!closed)close();}
        }
    }
    private static String line(InputStream in,int max)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        while(b.size()<max){
            int c=in.read();if(c==-1) throw new EOFException();
            if(c=='\n') return new String(b.toByteArray(),StandardCharsets.US_ASCII).replace("\r","");
            b.write(c);
        }
        throw new IOException("request too long");
    }
    private static void ascii(OutputStream out,String text)throws IOException{out.write(text.getBytes(StandardCharsets.US_ASCII));}
    private static void reply(OutputStream out,String status,String mime,byte[] data)throws IOException{
        ascii(out,"HTTP/1.1 "+status+"\r\nContent-Type: "+mime+"\r\nContent-Length: "+data.length+"\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n");
        out.write(data);out.flush();
    }
    private void handle(Socket s){
        boolean watching=false;
        try(Socket socket=s){
            socket.setSoTimeout(5000);socket.setTcpNoDelay(true);
            InputStream in=new BufferedInputStream(socket.getInputStream());
            OutputStream out=new BufferedOutputStream(socket.getOutputStream(),65536);
            String[] req=line(in,4096).split(" ");
            int total=0;
            while(true){String h=line(in,4096);total+=h.length();if(h.isEmpty())break;if(total>16384)throw new IOException();}
            if(req.length!=3||!"GET".equals(req[0])) {reply(out,"405 Method Not Allowed","text/plain",new byte[0]);return;}
            String path=req[1].split("\\?",2)[0],base="/"+key+"/";
            if(path.equals("/")){
                reply(out,"200 OK","text/html; charset=utf-8",login("").getBytes(StandardCharsets.UTF_8));
            }else if(path.equals("/connect")){
                String supplied=req[1].contains("?code=")?req[1].substring(req[1].indexOf("?code=")+6):"";
                int result=checkCode(supplied);
                if(result==1){
                    ascii(out,"HTTP/1.1 303 See Other\r\nLocation: "+base+"\r\nContent-Length: 0\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n");out.flush();
                } else reply(out,result==-1?"429 Too Many Requests":"401 Unauthorized","text/html; charset=utf-8",login(result==-1?"Çok fazla deneme. 30 saniye sonra tekrar deneyin.":"Bağlantı kodu yanlış.").getBytes(StandardCharsets.UTF_8));
            }else if(path.equals(base)){
                reply(out,"200 OK","text/html; charset=utf-8",html(req[1].contains("clean=1")).getBytes(StandardCharsets.UTF_8));
            }else if(path.equals(base+"stream.mjpg")){
                if(viewers.incrementAndGet()>5){viewers.decrementAndGet();reply(out,"503 Service Unavailable","text/plain",new byte[0]);return;}
                watching=true;
                ascii(out,"HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=cepframe\r\nCache-Control: no-store, no-cache, must-revalidate\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n");out.flush();
                long last=-1;
                while(!closed){
                    byte[] bytes;
                    synchronized(frameLock){
                        while(!closed&&(frame==null||seq==last)){frameLock.wait(1500);}
                        if(closed)break;
                        bytes=frame;last=seq;
                    }
                    ascii(out,"--cepframe\r\nContent-Type: image/jpeg\r\nContent-Length: "+bytes.length+"\r\n\r\n");
                    out.write(bytes);out.write(CRLF);out.flush();
                }
            }else if(path.equals(base+"snapshot.jpg")){
                byte[] bytes;synchronized(frameLock){bytes=frame;}
                if(bytes==null) reply(out,"503 Service Unavailable","text/plain","Kamera hazırlanıyor".getBytes(StandardCharsets.UTF_8));
                else reply(out,"200 OK","image/jpeg",bytes);
            }else reply(out,"404 Not Found","text/plain","Baglanti adresini kontrol edin.".getBytes(StandardCharsets.UTF_8));
        }catch(IOException|InterruptedException ex){if(ex instanceof InterruptedException)Thread.currentThread().interrupt();}
        finally{if(watching)viewers.decrementAndGet();sockets.remove(s);}
    }
    private synchronized int checkCode(String supplied){
        long now=System.nanoTime();
        if(codeLockedUntil!=0&&now<codeLockedUntil)return -1;
        if(codeLockedUntil!=0){codeLockedUntil=0;failedCodes=0;}
        if(code.equals(supplied)){failedCodes=0;return 1;}
        if(++failedCodes>=10){codeLockedUntil=now+30_000_000_000L;return -1;}
        return 0;
    }
    static String login(String message){
        return "<!doctype html><html lang=tr><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><meta name=referrer content=no-referrer><title>Cep WebCam · Bağlan</title><style>*{box-sizing:border-box}body{margin:0;background:#f8fafc;color:#0f172a;font:16px system-ui;min-height:100vh;display:grid;place-items:center;padding:20px}section{background:white;border:1px solid #e2e8f0;border-radius:18px;padding:30px;max-width:420px;width:100%;box-shadow:0 8px 40px #0f172a12}h1{margin:0}p{color:#64748b;line-height:1.6}input,button{width:100%;padding:14px;border:1px solid #cbd5e1;border-radius:10px;font:inherit;margin-top:12px}input{font-size:24px;letter-spacing:4px}button{background:#0284c7;color:white;font-weight:bold;border:0;cursor:pointer}small{color:#b91c1c}</style><section><h1>Cep WebCam</h1><p>Telefon ekranındaki 8 haneli bağlantı kodunu girin.</p><form action=/connect method=get><label for=code>Bağlantı kodu</label><input id=code name=code inputmode=numeric autocomplete=off maxlength=8 minlength=8 pattern='[0-9]{8}' required autofocus><small>"+message+"</small><button>Bağlan</button></form></section></html>";
    }
    static String html(boolean clean){
        return "<!doctype html><html lang=tr><meta charset=utf-8><meta name=viewport content='width=device-width, initial-scale=1'><meta name=referrer content=no-referrer><title>Cep WebCam</title><style>*{box-sizing:border-box}body{margin:0;background:#0b1220;color:#e2e8f0;font:15px system-ui;display:flex;flex-direction:column;height:100dvh}header{padding:12px 20px;display:flex;align-items:center;gap:12px;background:#111c2e}strong{font-size:18px}button,a{margin-left:auto;border:1px solid #334155;background:#1e293b;color:white;padding:8px 14px;border-radius:8px;text-decoration:none;cursor:pointer}a{margin-left:0}main{flex:1;min-height:0;display:grid;place-items:center;background:black}img{display:block;width:100%;height:100%;min-height:0;object-fit:contain}small{color:#94a3b8}.live{color:#4ade80}</style><body>"+
          (clean?"":"<header><strong>Cep WebCam</strong><span class=live>● Canlı</span><button onclick='document.querySelector(&quot;main&quot;).requestFullscreen()'>Tam ekran</button><a href=?clean=1>OBS görünümü</a><a href=snapshot.jpg target=_blank rel=noopener>Fotoğraf</a></header>")+
          "<main><img id=cam src=stream.mjpg alt='Kamera yayını bekleniyor'></main>"+
          "<script>const im=document.getElementById('cam');im.onerror=()=>setTimeout(()=>{im.src='stream.mjpg?t='+Date.now()},1200);</script></body></html>";
    }
    @Override public void close(){
        closed=true;try{server.close();}catch(IOException ignored){}
        synchronized(sockets){for(Socket s:sockets)try{s.close();}catch(IOException ignored){}sockets.clear();}
        synchronized(frameLock){frame=null;frameLock.notifyAll();}
        pool.shutdownNow();
    }
}
