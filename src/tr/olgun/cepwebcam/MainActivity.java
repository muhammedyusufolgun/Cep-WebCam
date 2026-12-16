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
    Button start,frontButton,backButton,rotateButton,helpButton,resetPair,revealPassword;
    Spinner quality,networkMode;
    AlertDialog pairingDialog;
    PairRequest pendingPair;
    Switch mirror;
    FrameLayout previewBox;
    ImageView preview;
    boolean front=false,active=false,startingPermission=false,visible=false,autoArmed=true,showPassword;
    SharedPreferences credentials;
    String cameraId,cameraPassword;
    android.net.wifi.WifiManager.MulticastLock multicastLock;
    int extraRotation;
    volatile long generation;
    NativeCameraServer server; CaptureEngine engine;
    LocalNetwork boundNetwork;
    volatile long lastPreview,lastFrameTime;
    volatile int frameWidth,frameHeight;
    volatile long frames;
    long previousFrames,previousTime,startTime;
    Bitmap visibleBitmap;
    final Runnable tick=new Runnable(){public void run(){refresh();ui.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        credentials=getSharedPreferences("local_camera",MODE_PRIVATE);
        cameraId=credentials.getString("id",null);
        cameraPassword=LocalCredentials.read(credentials);
        if(cameraId==null){cameraId=UUID.randomUUID().toString();credentials.edit().putString("id",cameraId).apply();}
        if(cameraPassword==null)renewPassword();
        showPassword=credentials.getString("trusted_peer",null)==null;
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
        start=button("Yayını başlat",true);start.setMinHeight(dp(54));start.setTextSize(17);start.setOnClickListener(v->{autoArmed=false;if(active)stop("Kamera durduruldu.");else beginWithPermission();});add(root,start);space(root,14);
        LinearLayout connectCard=card();add(connectCard,text("Bilgisayar bağlantısı",16,INK,true));space(connectCard,6);
        networkMode=new Spinner(this);
        ArrayAdapter<String> modes=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Ev Wi-Fi (varsayılan)","Mobil erişim noktası"});
        networkMode.setAdapter(modes);
        networkMode.setSelection(0);
        add(connectCard,networkMode);
        networkMode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int position,long id){if(!active)refresh();}
            public void onNothingSelected(AdapterView<?> p){}
        });
        connection=text("Ev Wi-Fi ağı kontrol ediliyor…",13,MUTED,false);add(connectCard,connection);space(connectCard,9);
        address=text("",13,INK,true);address.setTextIsSelectable(false);address.setPadding(dp(11),dp(12),dp(11),dp(12));address.setBackground(bg(0xfff1f5f9,0,8));add(connectCard,address);space(connectCard,9);
        add(connectCard,text("Windows 11: Ayarlar → Bluetooth ve cihazlar → Kameralar → Kamera ara. Cep WebCam'i seçip yukarıdaki kullanıcı adı ve parolayı girin.",12,MUTED,false));
        space(connectCard,8);
        revealPassword=button("Parolayı göster / gizle",false);
        revealPassword.setOnClickListener(v->{showPassword=!showPassword;showCredentials();});
        add(connectCard,revealPassword);space(connectCard,6);
        resetPair=button("Eşleşmeyi sıfırla",false);
        resetPair.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Eşleşmeyi sıfırla").setMessage("Kayıtlı bilgisayarın izni ve eski parola iptal edilecek. Windows'ta kamerayı yeniden eklemeniz gerekir.").setPositiveButton("Sıfırla",(d,w)->{autoArmed=false;if(active)stop("Eski eşleşme kapatıldı.");renewPassword();showPassword=true;showCredentials();beginWithPermission();}).setNegativeButton("Vazgeç",null).show());
        add(connectCard,resetPair);add(root,connectCard);space(root,12);
        LinearLayout settings=card();add(settings,text("Kamera ayarları",16,INK,true));space(settings,9);
        LinearLayout cameras=row();backButton=button("Arka kamera",true);frontButton=button("Ön kamera",false);
        backButton.setOnClickListener(v->{front=false;cameraSelection();});frontButton.setOnClickListener(v->{front=true;cameraSelection();});weighted(cameras,backButton);gap(cameras,8);weighted(cameras,frontButton);add(settings,cameras);space(settings,9);
        LinearLayout qualityRow=row();TextView qualityLabel=text("Çözünürlük",14,INK,true);qualityRow.addView(qualityLabel);
        quality=new Spinner(this);ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"480p · SD","720p · HD","1080p · Full HD"});quality.setAdapter(adapter);quality.setSelection(1);qualityRow.addView(quality,new LinearLayout.LayoutParams(0,dp(48),1));add(settings,qualityRow);
        LinearLayout opts=row();mirror=new Switch(this);mirror.setText("Ayna");mirror.setTextColor(INK);mirror.setOnCheckedChangeListener((b,c)->{CaptureEngine e=engine;if(e!=null)e.mirror=c;});weighted(opts,mirror);gap(opts,12);
        rotateButton=button("Döndür 90°",false);rotateButton.setOnClickListener(v->{extraRotation=(extraRotation+90)%360;if(engine!=null)engine.extraRotation=extraRotation;rotateButton.setText("Döndür "+extraRotation+"°");});weighted(opts,rotateButton);add(settings,opts);
        space(settings,5);settingsHint=text("Kamera ve çözünürlüğü yayın kapalıyken değiştirebilirsiniz.",12,MUTED,false);add(settings,settingsHint);add(root,settings);space(root,12);
        LinearLayout guide=card();add(guide,text("Nasıl kullanılır?",16,INK,true));space(guide,6);
        add(guide,text("1. Telefonu ve Windows 11 bilgisayarı aynı WPA2/WPA3 ev Wi-Fi ağına bağlayın. İnternet gerekmez.\n2. Cep WebCam açıkken yayın otomatik hazırlanır. Windows Kamera ayarlarında bir kez Kamera ara seçeneğini kullanın ve telefonun bağlantı isteğini onaylayın.\n3. Sonraki kullanımlarda Windows Kamera veya toplantı uygulamasında Cep WebCam'i seçin.",13,INK,false));
        space(guide,9);helpButton=button("Windows bağlantı adımları",false);helpButton.setOnClickListener(v->help());add(guide,helpButton);
        space(guide,9);add(guide,text("Sadece seçili özel yerel ağdaki onaylanan bilgisayar bağlanabilir. Bulut ve dış sunucu kullanılmaz. Windows ONVIF görüntüsü uçtan uca şifrelenmez; yalnızca parola korumalı güvenilir yerel ağda kullanın.",12,MUTED,false));add(root,guide);
        space(root,13);footer=text("Muhammed Yusuf OLGUN",12,MUTED,false);footer.setGravity(Gravity.CENTER);add(root,footer);
        controls();showCredentials();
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
    static boolean wifiInterface(String name){
        if(name==null)return false;
        name=name.toLowerCase(Locale.US);
        return name.startsWith("wlan")||name.startsWith("ap")||name.startsWith("swlan")||name.startsWith("wifi")||name.startsWith("softap");
    }
    boolean hotspotSelected(){return networkMode!=null&&networkMode.getSelectedItemPosition()==1;}
    LocalNetwork findLocal(){
        boolean hotspotMode=hotspotSelected();
        ArrayList<LocalNetwork> wifi=new ArrayList<>(),hotspot=new ArrayList<>();
        HashSet<String> clientInterfaces=new HashSet<>(),blockedInterfaces=new HashSet<>();
        try{
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            Network activeNetwork=cm.getActiveNetwork();
            for(Network n:cm.getAllNetworks()){
                NetworkCapabilities nc=cm.getNetworkCapabilities(n);
                LinkProperties lp=cm.getLinkProperties(n);
                if(nc==null||lp==null||lp.getInterfaceName()==null)continue;
                String name=lp.getInterfaceName();
                if(!nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)){
                    blockedInterfaces.add(name);continue;
                }
                clientInterfaces.add(name);
                for(LinkAddress la:lp.getLinkAddresses()){
                    try{
                        LocalNetwork candidate=new LocalNetwork(la.getAddress(),la.getPrefixLength(),name,false,n.getNetworkHandle());
                        if(n.equals(activeNetwork))wifi.add(0,candidate);else wifi.add(candidate);
                    }catch(IllegalArgumentException ignored){}
                }
            }
        }catch(Exception ignored){}
        if(!hotspotMode)return LocalNetwork.select(wifi,hotspot,false,active?boundNetwork:null);
        // Hotspot is a local Wi-Fi interface (not the mobile-data WAN interface).
        // Only known Wi-Fi interface names and actual private prefix/address pairs are accepted.
        try{
            Enumeration<NetworkInterface> ifs=NetworkInterface.getNetworkInterfaces();
            while(ifs!=null&&ifs.hasMoreElements()){
                NetworkInterface ni=ifs.nextElement();String name=ni.getName();
                if(!wifiInterface(name)||!ni.isUp()||blockedInterfaces.contains(name)||clientInterfaces.contains(name))continue;
                for(InterfaceAddress ia:ni.getInterfaceAddresses()){
                    try{hotspot.add(new LocalNetwork(ia.getAddress(),ia.getNetworkPrefixLength(),name,true));}catch(IllegalArgumentException ignored){}
                }
            }
        }catch(Exception ignored){}
        Comparator<LocalNetwork> order=(x,y)->{
            int c=x.interfaceName.compareTo(y.interfaceName);return c!=0?c:x.address.getHostAddress().compareTo(y.address.getHostAddress());
        };
        Collections.sort(hotspot,order);
        return LocalNetwork.select(wifi,hotspot,true,active?boundNetwork:null);
    }
    void showPairRequest(PairRequest request){
        ui.post(()->{
            if(!active||!request.pending()||isFinishing()){request.finish(false);return;}
            pendingPair=request;
            pairingDialog=new AlertDialog.Builder(this).setTitle("Bağlantı isteği")
                .setMessage(request.peer.getHostAddress()+"\n\nBu bilgisayara canlı kamera görüntüsü göndermeye izin veriyor musunuz? Yalnızca bu IP adresi yayın alabilir.")
                .setPositiveButton("İzin ver",(d,w)->request.finish(true))
                .setNegativeButton("Reddet",(d,w)->request.finish(false))
                .setOnCancelListener(d->request.finish(false)).create();
            pairingDialog.setOnDismissListener(d->{request.finish(false);if(pendingPair==request){pendingPair=null;pairingDialog=null;}});
            pairingDialog.show();
            ui.postDelayed(()->{if(pendingPair==request){request.finish(false);if(pairingDialog!=null)pairingDialog.dismiss();}},25000);
        });
    }
    void renewPassword(){
        byte[] bytes=new byte[8];new java.security.SecureRandom().nextBytes(bytes);
        cameraPassword=DigestAuth.hex(bytes);
        credentials.edit().remove("trusted_peer").remove("trusted_scope").apply();
        if(!LocalCredentials.write(credentials,cameraPassword))notifyUser("Güvenli parola deposu kullanılamadı; parola yalnızca bu oturum için geçerli.");
    }
    void showCredentials(){
        if(address!=null)address.setText("Windows kamerası: Cep WebCam\nKullanıcı: cep\nParola: "+(showPassword?cameraPassword:"••••••••••••••••")+(boundNetwork==null?"":"\nYerel IP: "+boundNetwork.address.getHostAddress()));
    }
    void releaseMulticast(){
        if(multicastLock!=null){try{if(multicastLock.isHeld())multicastLock.release();}catch(Exception ignored){}multicastLock=null;}
    }
    void beginWithPermission(){
        if(!visible||active||startingPermission)return;
        autoArmed=false;
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            startingPermission=true;requestPermissions(new String[]{Manifest.permission.CAMERA},19);return;
        }
        begin();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){
        super.onRequestPermissionsResult(r,p,g);
        if(r==19){startingPermission=false;if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&visible)begin();else notifyUser("Yayın için kamera izni gerekli.");}
    }
    void begin(){
        if(active||!visible||isFinishing())return;
        LocalNetwork net=findLocal();if(net==null){notifyUser(hotspotSelected()?"Mobil erişim noktası bulunamadı. Android ayarlarından açın.":"Ev Wi-Fi ağı bulunamadı. Telefonu ve bilgisayarı aynı ağa bağlayın.");return;}
        final String scope=net.address.getHostAddress()+"/"+net.prefix+"/"+net.interfaceName;
        try{
            android.net.wifi.WifiManager wm=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
            multicastLock=wm.createMulticastLock("cepwebcam-local-discovery");multicastLock.setReferenceCounted(false);multicastLock.acquire();
            server=new NativeCameraServer(net,cameraId,cameraPassword,new NativeCameraServer.Trust(){
                public String known(){return scope.equals(credentials.getString("trusted_scope",""))?credentials.getString("trusted_peer",null):null;}
                public void save(String peer){credentials.edit().putString("trusted_scope",scope).putString("trusted_peer",peer).apply();}
            },this::showPairRequest);
        }catch(Exception e){releaseMulticast();notifyUser("Yerel kamera başlatılamadı: "+e.getClass().getSimpleName()+". Wi-Fi veya portları kontrol edin.");return;}
        boundNetwork=net;active=true;startTime=SystemClock.elapsedRealtime();lastPreview=0;lastFrameTime=0;frameWidth=0;frameHeight=0;frames=0;previousFrames=0;previousTime=startTime;
        long token=++generation;
        final NativeCameraServer local=server;
        int height=new int[]{480,720,1080}[quality.getSelectedItemPosition()];
        engine=new CaptureEngine(this,front,height,mirror.isChecked(),degrees(),new CaptureEngine.Listener(){
            public void ready(int w,int h){ui.post(()->{if(generation==token&&active)info.setText("Kamera açıldı · görüntü hazırlanıyor");});}
            public void frame(byte[] jpg,int w,int h){
                if(generation!=token)return;
                local.publish(jpg,w,h);long now=SystemClock.elapsedRealtime();lastFrameTime=now;frameWidth=w;frameHeight=h;frames++;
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
        info.setText("Yerel ağ kamerası başlatılıyor…");showCredentials();controls();refresh();
    }
    void controls(){
        boolean enabled=active;
        networkMode.setEnabled(!enabled);networkMode.setAlpha(enabled?.5f:1f);
        frontButton.setEnabled(!enabled);backButton.setEnabled(!enabled);quality.setEnabled(!enabled);rotateButton.setEnabled(!enabled);
        frontButton.setAlpha(enabled?.5f:1);backButton.setAlpha(enabled?.5f:1);quality.setAlpha(enabled?.5f:1);
        start.setText(active?"Yayını durdur":"Yayını başlat");
        start.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x20ffffff),bg(active?RED:BLUE,0,12),null));
        start.setTextColor(WHITE);
    }
    void stop(String reason){
        ++generation;active=false;
        CaptureEngine old=engine;engine=null;if(old!=null)old.close();
        NativeCameraServer s=server;server=null;if(s!=null)s.close();releaseMulticast();
        if(pendingPair!=null)pendingPair.finish(false);
        if(pairingDialog!=null)pairingDialog.dismiss();
        boundNetwork=null;preview.setImageDrawable(null);visibleBitmap=null;
        previewHint.setText("Kamera kapalı");previewHint.setVisibility(View.VISIBLE);
        info.setText(reason);showCredentials();controls();refresh();
    }
    void refresh(){
        if(connection==null||status==null)return;
        LocalNetwork net=findLocal();
        if(active&&(!Objects.equals(net,boundNetwork))){autoArmed=false;stop("Yerel ağ değişti. Kamera güvenlik için kapatıldı.");return;}
        if(!active&&visible&&autoArmed&&!startingPermission&&net!=null){beginWithPermission();return;}
        String approved=server==null?null:server.approvedAddress();
        connection.setText(net==null?(hotspotSelected()?"● Mobil erişim noktası bulunamadı":"● Ev Wi-Fi ağına bağlanın"):"● "+net.label()+" · "+net.address.getHostAddress()+(active?(approved==null?"\nWindows kamera aramasına hazır":"\nOnaylanan bilgisayar: "+approved):""));
        connection.setTextColor(net==null?MUTED:GREEN);
        if(active){
            long now=SystemClock.elapsedRealtime();
            // Resolution/orientation remains fixed for the native camera profile during a session.
            if(now-startTime>12000&&(lastFrameTime==0||now-lastFrameTime>12000)){stop("Kamera görüntüsü alınamadı. Tekrar başlatın.");return;}
            boolean ready=lastFrameTime>0&&now-lastFrameTime<5000;
            status.setText(ready?"● YAYINDA":"● BEKLENİYOR");status.setTextColor(ready?GREEN:MUTED);
            if(frameWidth>0&&now-previousTime>=990){
                long count=frames;double fps=(count-previousFrames)*1000d/(now-previousTime);previousFrames=count;previousTime=now;
                info.setText(frameWidth+" × "+frameHeight+"  ·  "+String.format(Locale.US,"%.0f",fps)+" FPS  ·  "+server.count()+" bağlantı");
            }
        }else{status.setText("● HAZIR");status.setTextColor(MUTED);}
    }
    void notifyUser(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    void help(){
        new AlertDialog.Builder(this).setTitle("Windows 11 yerleşik ağ kamerası").setMessage(
        "1. Telefon ve bilgisayarı aynı ev ağına bağlayın.\n"+
        "2. Windows Ayarlar → Bluetooth ve cihazlar → Kameralar → Kamera ara.\n"+
        "3. Cep WebCam'i seçin; kullanıcı adı cep, parola telefon ekranında. Telefonda isteği onaylayın.\n"+
        "4. Windows Kamera uygulamasında veya toplantı uygulamasının kamera listesinde Cep WebCam'i seçin.\n\n"+
        "İlk Windows eşleştirmesi işletim sistemi gereği elle yapılır. Sonraki oturumlarda kayıtlı eşleşme ve parola korunur. Telefon uygulaması arka plana geçtiğinde yayın kapanır. Windows 11 ONVIF uyumluluğu fiziksel cihazda doğrulanmalıdır.")
        .setPositiveButton("Tamam",null).show();
    }
    @Override protected void onStart(){
        super.onStart();visible=true;autoArmed=true;ui.post(this::refresh);
    }
    @Override protected void onStop(){
        visible=false;autoArmed=false;
        super.onStop();
        if(active)stop("Uygulama arka plana geçti; kamera güvenlik için kapatıldı.");
    }
    @Override protected void onDestroy(){visible=false;autoArmed=false;ui.removeCallbacks(tick);if(active)stop("Kamera kapatıldı.");releaseMulticast();super.onDestroy();}
}
