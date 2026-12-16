package tr.olgun.cepwebcam;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.net.*;
import android.view.*;
import android.widget.*;
import java.net.*;
import java.util.*;

public final class MainActivity extends Activity {
    final int BG=0xfff8fafc,WHITE=0xffffffff,INK=0xff0f172a,MUTED=0xff64748b,BLUE=0xff0284c7,LINE=0xffe2e8f0,DARK=0xff0b1220,GREEN=0xff15803d,RED=0xffb91c1c;
    Handler ui=new Handler(Looper.getMainLooper());
    LinearLayout root;
    TextView status, connection, address, info, previewHint, footer, settingsHint;
    Button start,copy,obsCopy,frontButton,backButton,rotateButton,helpButton;
    Spinner quality;
    Switch mirror;
    FrameLayout previewBox;
    ImageView preview;
    boolean front=false,active=false,startingPermission=false;
    int extraRotation;
    volatile long generation;
    StreamServer server; CaptureEngine engine;
    InetAddress boundAddress;
    volatile long lastPreview,lastFrameTime;
    volatile int frameWidth,frameHeight;
    volatile long frames;
    long previousFrames,previousTime,startTime;
    Bitmap visibleBitmap;
    final Runnable tick=new Runnable(){public void run(){refresh();ui.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        build();
        refresh();ui.postDelayed(tick,1000);
    }
    int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    GradientDrawable bg(int fill,int stroke,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(radius));if(stroke!=0)d.setStroke(dp(1),stroke);return d;
    }
    TextView text(String s,int sp,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(sp);if(bold)t.setTypeface(null,Typeface.BOLD);return t;
    }
    LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    void space(LinearLayout l,int h){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(h)));}
    void gap(LinearLayout l,int w){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(dp(w),1));}
    void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    void weighted(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(0,-2,1));}
    LinearLayout card(){LinearLayout l=col();l.setPadding(dp(14),dp(13),dp(14),dp(13));l.setBackground(bg(WHITE,LINE,14));return l;}
    Button button(String t,boolean solid){
        Button b=new Button(this);b.setAllCaps(false);b.setText(t);b.setTextSize(14);b.setTypeface(null,Typeface.BOLD);
        b.setMinHeight(dp(46));b.setMinimumHeight(dp(46));b.setPadding(dp(11),dp(9),dp(11),dp(9));setButton(b,solid);return b;
    }
    void setButton(Button b,boolean solid){
        b.setTextColor(solid?WHITE:BLUE);b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x240284c7),bg(solid?BLUE:0xffeff6ff,solid?0:0xffbae6fd,10),null));
    }
    void build(){
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);scroll.setClipToPadding(false);
        scroll.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(i.left,i.top,i.right,i.bottom);}
            else v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        root=col();root.setPadding(dp(16),dp(14),dp(16),dp(16));scroll.addView(root);setContentView(scroll);scroll.requestApplyInsets();
        LinearLayout header=row();
        ImageView logo=new ImageView(this);logo.setImageResource(tr.olgun.cepwebcam.R.drawable.ic_camera);logo.setBackground(bg(0xff075985,0,10));logo.setClipToOutline(true);
        header.addView(logo,new LinearLayout.LayoutParams(dp(48),dp(48)));gap(header,12);
        LinearLayout titles=col();add(titles,text("Cep WebCam",24,INK,true));add(titles,text("Kablosuz bilgisayar kamerası",12,MUTED,false));header.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
        status=text("● HAZIR",12,MUTED,true);header.addView(status);add(root,header);space(root,15);
        previewBox=new FrameLayout(this);previewBox.setBackground(bg(DARK,0,14));previewBox.setClipToOutline(true);
        preview=new ImageView(this);preview.setScaleType(ImageView.ScaleType.FIT_CENTER);previewBox.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout placeholder=col();placeholder.setGravity(Gravity.CENTER);
        previewHint=text("Kamera kapalı",17,0xffcbd5e1,true);previewHint.setGravity(Gravity.CENTER);
        placeholder.addView(previewHint);
        previewBox.addView(placeholder,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        addPreviewSize();space(root,9);
        info=text("Canlı yayın başlatılmadı",12,MUTED,false);add(root,info);space(root,13);
        start=button("Yayını başlat",true);start.setMinHeight(dp(54));start.setTextSize(17);start.setOnClickListener(v->{if(active)stop("Yayın durduruldu.");else beginWithPermission();});add(root,start);space(root,14);
        LinearLayout connectCard=card();add(connectCard,text("Bilgisayar bağlantısı",16,INK,true));space(connectCard,6);
        connection=text("Wi-Fi ağı kontrol ediliyor…",13,MUTED,false);add(connectCard,connection);space(connectCard,9);
        address=text("Yayın başlayınca adres burada görünecek.",13,INK,true);address.setTextIsSelectable(true);address.setPadding(dp(11),dp(12),dp(11),dp(12));address.setBackground(bg(0xfff1f5f9,0,8));add(connectCard,address);space(connectCard,9);
        LinearLayout actions=row();
        copy=button("Adresi kopyala",false);copy.setOnClickListener(v->copy(false));weighted(actions,copy);gap(actions,8);
        obsCopy=button("OBS adresi",false);obsCopy.setOnClickListener(v->copy(true));weighted(actions,obsCopy);add(connectCard,actions);
        add(root,connectCard);space(root,12);
        LinearLayout settings=card();add(settings,text("Kamera ayarları",16,INK,true));space(settings,9);
        LinearLayout cameras=row();backButton=button("Arka kamera",true);frontButton=button("Ön kamera",false);
        backButton.setOnClickListener(v->{front=false;cameraSelection();});frontButton.setOnClickListener(v->{front=true;cameraSelection();});weighted(cameras,backButton);gap(cameras,8);weighted(cameras,frontButton);add(settings,cameras);space(settings,9);
        LinearLayout qualityRow=row();TextView qualityLabel=text("Çözünürlük",14,INK,true);qualityRow.addView(qualityLabel);
        quality=new Spinner(this);ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"480p · SD","720p · HD","1080p · Full HD"});quality.setAdapter(adapter);quality.setSelection(1);qualityRow.addView(quality,new LinearLayout.LayoutParams(0,dp(48),1));add(settings,qualityRow);
        LinearLayout opts=row();mirror=new Switch(this);mirror.setText("Ayna");mirror.setTextColor(INK);mirror.setOnCheckedChangeListener((b,c)->{CaptureEngine e=engine;if(e!=null)e.mirror=c;});weighted(opts,mirror);gap(opts,12);
        rotateButton=button("Döndür 90°",false);rotateButton.setOnClickListener(v->{extraRotation=(extraRotation+90)%360;if(engine!=null)engine.extraRotation=extraRotation;rotateButton.setText("Döndür "+extraRotation+"°");});weighted(opts,rotateButton);add(settings,opts);
        space(settings,5);settingsHint=text("Kamera ve çözünürlüğü yayın kapalıyken değiştirebilirsiniz.",12,MUTED,false);add(settings,settingsHint);add(root,settings);space(root,12);
        LinearLayout guide=card();add(guide,text("Nasıl kullanılır?",16,INK,true));space(guide,6);
        add(guide,text("1. Telefonu ve bilgisayarı aynı güvenilir Wi-Fi ağına bağlayın.\n2. Yayını başlatın, ekrandaki kısa adresi bilgisayarın tarayıcısına yazın ve bağlantı kodunu girin.\n3. Toplantı uygulamalarında kamera olarak kullanmak için OBS sanal kamerayı yapılandırın.",13,INK,false));
        space(guide,9);helpButton=button("OBS kurulum adımları",false);helpButton.setOnClickListener(v->help());add(guide,helpButton);
        space(guide,9);add(guide,text("Yayın yalnızca uygulama ekrandayken çalışır. Yerel HTTP görüntüsü şifrelenmez; adresi yalnızca güvendiğiniz kişilerle paylaşın.",12,MUTED,false));add(root,guide);
        space(root,13);footer=text("Muhammed Yusuf OLGUN",12,MUTED,false);footer.setGravity(Gravity.CENTER);add(root,footer);
        controls();
    }
    void addPreviewSize(){
        boolean landscape=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        root.addView(previewBox,new LinearLayout.LayoutParams(-1,dp(landscape?210:230)));
    }
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        previewBox.getLayoutParams().height=dp(c.orientation==Configuration.ORIENTATION_LANDSCAPE?210:230);previewBox.requestLayout();
        if(engine!=null)engine.displayDegrees=degrees();
    }
    void cameraSelection(){setButton(backButton,!front);setButton(frontButton,front);mirror.setChecked(front);}
    int degrees(){
        int r=getWindowManager().getDefaultDisplay().getRotation();
        return r==Surface.ROTATION_90?90:r==Surface.ROTATION_180?180:r==Surface.ROTATION_270?270:0;
    }
    InetAddress findWifi(){
        try{
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            for(Network n:cm.getAllNetworks()){
                NetworkCapabilities nc=cm.getNetworkCapabilities(n);
                if(nc==null||!nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN))continue;
                LinkProperties lp=cm.getLinkProperties(n);if(lp==null)continue;
                for(LinkAddress la:lp.getLinkAddresses()){
                    InetAddress a=la.getAddress();if(a instanceof Inet4Address&&!a.isLoopbackAddress()&&!a.isLinkLocalAddress())return a;
                }
            }
            // Phone hotspot: only recognize Wi-Fi/AP interface names, not cellular or VPN.
            Enumeration<NetworkInterface> ifs=NetworkInterface.getNetworkInterfaces();
            while(ifs!=null&&ifs.hasMoreElements()){
                NetworkInterface ni=ifs.nextElement();String name=ni.getName().toLowerCase(Locale.US);
                if(!(name.startsWith("wlan")||name.startsWith("ap")||name.startsWith("swlan")||name.startsWith("wifi")||name.startsWith("softap"))||!ni.isUp())continue;
                Enumeration<InetAddress> addresses=ni.getInetAddresses();
                while(addresses.hasMoreElements()){
                    InetAddress a=addresses.nextElement();if(a instanceof Inet4Address&&a.isSiteLocalAddress()&&!a.isLoopbackAddress())return a;
                }
            }
        }catch(Exception ignored){}
        return null;
    }
    void beginWithPermission(){
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            startingPermission=true;requestPermissions(new String[]{Manifest.permission.CAMERA},19);return;
        }
        begin();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){
        super.onRequestPermissionsResult(r,p,g);
        if(r==19){startingPermission=false;if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)begin();else notifyUser("Yayın için kamera izni gerekli.");}
    }
    void begin(){
        if(active||isFinishing())return;
        InetAddress ip=findWifi();if(ip==null){notifyUser("Önce telefonu Wi-Fi ağına bağlayın.");return;}
        try{server=new StreamServer(ip);}catch(Exception e){notifyUser("Yerel yayın başlatılamadı: "+e.getClass().getSimpleName());return;}
        boundAddress=ip;active=true;startTime=SystemClock.elapsedRealtime();lastPreview=0;lastFrameTime=0;frameWidth=0;frameHeight=0;frames=0;previousFrames=0;previousTime=startTime;
        long token=++generation;
        final StreamServer local=server;
        int height=new int[]{480,720,1080}[quality.getSelectedItemPosition()];
        engine=new CaptureEngine(this,front,height,mirror.isChecked(),degrees(),new CaptureEngine.Listener(){
            public void ready(int w,int h){ui.post(()->{if(generation==token&&active)info.setText("Kamera açıldı · görüntü hazırlanıyor");});}
            public void frame(byte[] jpg,int w,int h){
                if(generation!=token)return;
                local.publish(jpg);long now=SystemClock.elapsedRealtime();lastFrameTime=now;frameWidth=w;frameHeight=h;frames++;
                if(now-lastPreview<260)return;
                lastPreview=now;
                BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=Math.max(w,h)>1200?2:1;
                Bitmap bm=BitmapFactory.decodeByteArray(jpg,0,jpg.length,options);if(bm==null)return;
                ui.post(()->{
                    if(generation!=token||!active){bm.recycle();return;}
                    previewHint.setVisibility(View.GONE);preview.setImageBitmap(bm);visibleBitmap=bm;
                });
            }
            public void error(String msg){ui.post(()->{if(generation==token&&active){stop(msg);notifyUser(msg);}});}
        });
        engine.extraRotation=extraRotation;engine.start();
        previewHint.setText("Kamera açılıyor…");previewHint.setVisibility(View.VISIBLE);
        info.setText("Yerel yayın başlatılıyor…");address.setText(server.baseUrl()+"\nBağlantı kodu: "+server.code());controls();refresh();
    }
    void controls(){
        boolean enabled=active;
        copy.setEnabled(enabled);obsCopy.setEnabled(enabled);copy.setAlpha(enabled?1f:.38f);obsCopy.setAlpha(enabled?1f:.38f);
        frontButton.setEnabled(!enabled);backButton.setEnabled(!enabled);quality.setEnabled(!enabled);
        frontButton.setAlpha(enabled?.5f:1);backButton.setAlpha(enabled?.5f:1);quality.setAlpha(enabled?.5f:1);
        start.setText(active?"Yayını durdur":"Yayını başlat");
        start.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x20ffffff),bg(active?RED:BLUE,0,12),null));
        start.setTextColor(WHITE);
    }
    void stop(String reason){
        ++generation;active=false;
        CaptureEngine old=engine;engine=null;if(old!=null)old.close();
        StreamServer s=server;server=null;if(s!=null)s.close();
        boundAddress=null;preview.setImageDrawable(null);visibleBitmap=null;
        previewHint.setText("Kamera kapalı");previewHint.setVisibility(View.VISIBLE);
        info.setText(reason);address.setText("Yayın başlayınca adres burada görünecek.");controls();refresh();
    }
    void refresh(){
        InetAddress ip=findWifi();
        if(active&&(!Objects.equals(ip,boundAddress))){stop("Wi-Fi bağlantısı değişti. Yayını yeniden başlatın.");return;}
        connection.setText(ip==null?"● Wi-Fi bağlı değil":"● Yerel ağ · "+ip.getHostAddress());connection.setTextColor(ip==null?MUTED:GREEN);
        if(active){
            long now=SystemClock.elapsedRealtime();
            if(engine!=null)engine.displayDegrees=degrees();
            if(now-startTime>12000&&(lastFrameTime==0||now-lastFrameTime>12000)){stop("Kamera görüntüsü alınamadı. Tekrar başlatın.");return;}
            boolean ready=lastFrameTime>0&&now-lastFrameTime<5000;
            status.setText(ready?"● YAYINDA":"● BEKLENİYOR");status.setTextColor(ready?GREEN:MUTED);
            if(frameWidth>0&&now-previousTime>=990){
                long count=frames;double fps=(count-previousFrames)*1000d/(now-previousTime);previousFrames=count;previousTime=now;
                info.setText(frameWidth+" × "+frameHeight+"  ·  "+String.format(Locale.US,"%.0f",fps)+" FPS  ·  "+server.count()+" bağlantı");
            }
        }else{status.setText("● HAZIR");status.setTextColor(MUTED);}
    }
    void copy(boolean clean){
        if(server==null)return;
        String value=server.url()+(clean?"?clean=1":"");
        ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Cep WebCam",value));
        notifyUser(clean?"OBS adresi kopyalandı.":"Bağlantı adresi kopyalandı.");
    }
    void notifyUser(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    void help(){
        new AlertDialog.Builder(this).setTitle("Bilgisayarda sanal kamera").setMessage(
        "Windows, macOS veya Linux bilgisayarda (OBS sanal kamera desteği varsa):\n\n"+
        "1. OBS Studio'yu kurun ve açın.\n2. Telefonda yayını başlatın. Bilgisayarda tarayıcıdan kısa adresi açın, kodu girin ve OBS görünümüne tıklayın. Tarayıcı adresini kopyalayın. (Alternatif: telefonda OBS adresi düğmesiyle doğrudan adresi alın.)\n3. OBS → Kaynaklar → + → Tarayıcı (Browser). Yerel dosya seçili olmasın. Kopyalanan adresi girin. Genişliği 1280, yüksekliği 720 yapın; gerekirse boyutları değiştirin.\n4. OBS'de Sanal Kamerayı Başlat seçeneğini kullanın. Toplantı uygulamasında OBS Virtual Camera'yı seçin.\n\nBu sürüm yalnızca görüntü gönderir. Bilgisayar mikrofonunu kullanabilirsiniz. Yeni yayın başlatıldığında bağlantı adresi yenilenir.").setPositiveButton("Tamam",null).show();
    }
    @Override protected void onStop(){
        super.onStop();
        if(active)stop("Uygulama arka plana geçti; yayın güvenlik için kapatıldı.");
    }
    @Override protected void onDestroy(){ui.removeCallbacks(tick);if(active)stop("Yayın kapatıldı.");super.onDestroy();}
}
