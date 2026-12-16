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
    LinearLayout root, cablePanel, connectionDetails;
    Button usbSettings, detailsButton, grayEffect;
    TextView controlNote;
    boolean nativeOwned,detailsExpanded,detailsTouched;
    TextView usbStatus;
    private boolean receiverRegistered,observerRegistered;
    private final android.database.ContentObserver dataObserver=new android.database.ContentObserver(ui){
        @Override public void onChange(boolean selfChange){if(visible&&active)refresh();}
    };
    private final BroadcastReceiver usbReceiver=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
        if(!visible)return;
        if(active&&UsbPolicy.ACTION.equals(i.getAction())&&UsbPolicy.systemOwnsCamera(usbFlag(i,"connected"),usbFlag(i,"uvc"))){shutdown("Kamera Android sistemine devredildi.");}
        if(server!=null&&UsbPolicy.ACTION.equals(i.getAction())&&!UsbPolicy.tetherReady(usbFlag(i,"connected"),usbFlag(i,"configured"),usbFlag(i,"rndis"),usbFlag(i,"ncm"),usbFlag(i,"uvc"),offline())){
            shutdown("USB yayın bağlantısı kapatıldı.");failedNetwork=null;
        }
        refresh();
    }};
    TextView status, connection, address, info, previewHint, footer, settingsHint, effectStatus, pairingStatus, videoStatus;
    Button start,frontButton,backButton,rotateButton,helpButton,resetPair,armPair,revealPassword,editLogin,portraitButton,landscapeButton,normalEffect,personEffect,imageEffect,chooseImage;
    Spinner quality,codecMode;
    AlertDialog pairingDialog;
    PairRequest pendingPair;
    Switch mirror;
    FrameLayout previewBox,screen,fullScreenPanel;
    ScrollView normalPanel;
    ImageView preview,fullPreview;
    TextView fullHint;
    volatile boolean fullScreen;
    boolean front=false,portrait=false,retiring=false,active=false,startingPermission=false,visible=false,autoArmed=true,userPaused=false,showPassword;
    SharedPreferences credentials;
    String cameraId,cameraPassword,cameraUsername;
    int effectMode=0,selectedHeight=720;boolean preferAvc=true,windowsCompatible=true;
    Switch windowsMode;String lastDiagnostics="Henüz bağlantı günlüğü yok.";
    
    int extraRotation;
    volatile long generation;
    NativeCameraServer server; CaptureEngine engine;
    LocalNetwork boundNetwork,failedNetwork;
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
        lastDiagnostics=credentials.getString("last_connection_log",lastDiagnostics);
        cameraId=credentials.getString("id",null);
        cameraPassword=LocalCredentials.read(credentials);
        cameraUsername=credentials.getString("camera_user","cep");if(!CredentialRules.validUser(cameraUsername))cameraUsername="cep";
        front=credentials.getBoolean("front_camera",false);portrait=credentials.getBoolean("portrait_output",false);
        windowsCompatible=credentials.getBoolean("windows_compatible",true);
        // Media profile IDs/URIs changed; never reuse cached Windows v2.3 profiles.
        if(credentials.getInt("profile_revision",0)<30){
            cameraId=UUID.randomUUID().toString();
            credentials.edit().putString("id",cameraId).putInt("profile_revision",30).remove("trusted_peer").remove("trusted_scope").remove("onvif_profiles").commit();
        }
        preferAvc=credentials.getBoolean("prefer_avc",true);selectedHeight=credentials.getInt("output_height",720);if(selectedHeight!=480&&selectedHeight!=720&&selectedHeight!=1080)selectedHeight=720;
        effectMode=credentials.getInt("effect_mode",0);if(effectMode<0||effectMode>BackgroundMask.GRAY)effectMode=0;
        if(cameraId==null){cameraId=UUID.randomUUID().toString();credentials.edit().putString("id",cameraId).apply();}
        if(cameraPassword==null)renewPassword();
        showPassword=false;credentials.edit().remove("usb_tether_mode").apply();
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
        root=col();root.setPadding(dp(16),dp(14),dp(16),dp(16));scroll.addView(root);
        screen=new FrameLayout(this);normalPanel=scroll;screen.addView(scroll,new FrameLayout.LayoutParams(-1,-1));setContentView(screen);scroll.requestApplyInsets();
        LinearLayout header=col();header.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView title=text("Cep WebCam",26,INK,true);title.setGravity(Gravity.CENTER);add(header,title);
        TextView subtitle=text("Telefonunuzu USB kablosuyla bilgisayar kamerası olarak kullanın.",13,MUTED,false);subtitle.setGravity(Gravity.CENTER);add(header,subtitle);
        add(root,header);space(root,13);
        LinearLayout statusCard=card();
        LinearLayout sr=row();status=text("● HAZIR",12,MUTED,true);sr.addView(status,new LinearLayout.LayoutParams(0,-2,1));usbSettings=button("USB ayarları",false);usbSettings.setOnClickListener(v->openUsbSettings());sr.addView(usbSettings,new LinearLayout.LayoutParams(-2,-2));add(statusCard,sr);
        space(statusCard,6);usbStatus=text("USB bağlantısı kontrol ediliyor…",13,MUTED,false);add(statusCard,usbStatus);add(root,statusCard);space(root,12);
        cablePanel=col();add(root,cablePanel);
        previewBox=new FrameLayout(this);previewBox.setBackground(bg(DARK,0,14));previewBox.setClipToOutline(true);
        preview=new ImageView(this);preview.setScaleType(ImageView.ScaleType.FIT_CENTER);previewBox.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout placeholder=col();placeholder.setGravity(Gravity.CENTER);
        previewHint=text("Kamera kapalı",17,0xffcbd5e1,true);previewHint.setGravity(Gravity.CENTER);
        placeholder.addView(previewHint);
        previewBox.addView(placeholder,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        addPreviewSize();
        // One gesture on the actual preview; no Activity restart or camera/network interruption.
        bindPreviewTap(previewBox);
        TextView screenHelp=text("Büyütmek veya küçültmek için görüntüye dokunun",12,MUTED,false);screenHelp.setGravity(Gravity.CENTER);screenHelp.setPadding(0,dp(6),0,0);add(cablePanel,screenHelp);
        space(cablePanel,9);
        info=text("Kamera hazırlanıyor",12,MUTED,false);add(cablePanel,info);space(cablePanel,13);
        start=button("Kamerayı aç",true);start.setMinHeight(dp(48));start.setTextSize(16);start.setOnClickListener(v->{
            if(nativeOwned){openUsbSettings();return;}
            if(active){userPaused=true;autoArmed=false;stop("Kamera durduruldu.");}else{userPaused=false;failedNetwork=null;autoArmed=true;beginWithPermission();}
        });add(cablePanel,start);space(cablePanel,14);
        LinearLayout connectCard=card();connectionDetails=connectCard;add(connectCard,text("Bilgisayar bağlantısı",16,INK,true));space(connectCard,6);
        connection=text("USB kablolu ağ kontrol ediliyor…",13,MUTED,false);add(connectCard,connection);space(connectCard,9);
        address=text("",13,INK,true);address.setTextIsSelectable(false);address.setPadding(dp(11),dp(12),dp(11),dp(12));address.setBackground(bg(0xfff1f5f9,0,8));add(connectCard,address);space(connectCard,9);
        add(connectCard,text("Windows 11: Ayarlar → Bluetooth ve cihazlar → Kameralar → Kamera ara. Önce aşağıdaki eşleştirme iznini açın, MYO-Cep-WebCam kamerasını seçip yukarıdaki kullanıcı adı ve parolayı girin.",12,MUTED,false));
        space(connectCard,8);
        revealPassword=button("Parolayı göster / gizle",false);
        revealPassword.setOnClickListener(v->{showPassword=!showPassword;showCredentials();});
        add(connectCard,revealPassword);space(connectCard,6);
        editLogin=button("Kullanıcı adı / parola düzenle",false);editLogin.setOnClickListener(v->editCredentials());add(connectCard,editLogin);space(connectCard,6);
        armPair=button("Windows eşleştirmesine izin ver",true);armPair.setOnClickListener(v->requestPairing());add(connectCard,armPair);space(connectCard,6);
        pairingStatus=text("Eşleşme durumu: bekleniyor",12,MUTED,false);add(connectCard,pairingStatus);space(connectCard,6);videoStatus=text("Video bağlantısı: bekleniyor",12,MUTED,false);add(connectCard,videoStatus);space(connectCard,6);
        resetPair=button("Eşleşmeyi sıfırla",false);
        resetPair.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Eşleşmeyi sıfırla").setMessage("Kayıtlı bilgisayar izni silinecek. Kullanıcı adı ve parola değişmeyecek. Windows kamerasını kaldırıp yeniden ekleyin.").setPositiveButton("Sıfırla",(d,w)->{
            boolean restart=active;if(restart)shutdown("Önceki Windows eşleşmesi kaldırıldı.");cameraId=UUID.randomUUID().toString();credentials.edit().putString("id",cameraId).remove("trusted_peer").remove("trusted_scope").remove("onvif_profiles").commit();showPassword=true;showCredentials();
            if(restart){autoArmed=true;beginWithPermission();}
        }).setNegativeButton("Vazgeç",null).show());
        add(connectCard,resetPair);space(connectCard,6);
        Button traceButton=button("Bağlantı günlüğü",false);traceButton.setOnClickListener(v->showDiagnostics());add(connectCard,traceButton);space(connectCard,6);
        LinearLayout settings=card();add(settings,text("Kamera ayarları",16,INK,true));space(settings,9);
        LinearLayout cameras=row();backButton=button("Arka kamera",true);frontButton=button("Ön kamera",false);
        backButton.setOnClickListener(v->selectCamera(false));frontButton.setOnClickListener(v->selectCamera(true));weighted(cameras,backButton);gap(cameras,8);weighted(cameras,frontButton);add(settings,cameras);space(settings,9);
        LinearLayout direction=row();portraitButton=button("Dikey",portrait);landscapeButton=button("Yatay",!portrait);
        portraitButton.setOnClickListener(v->selectOrientation(true));landscapeButton.setOnClickListener(v->selectOrientation(false));weighted(direction,portraitButton);gap(direction,8);weighted(direction,landscapeButton);add(settings,direction);space(settings,7);
        windowsMode=new Switch(this);windowsMode.setText("Windows uyumluluk modu · 480p / MJPEG");windowsMode.setTextColor(INK);windowsMode.setChecked(windowsCompatible);add(settings,windowsMode);
        add(settings,text("15 FPS · 480p.",12,MUTED,false));space(settings,6);
        LinearLayout qualityRow=row();TextView qualityLabel=text("Çözünürlük",14,INK,true);qualityRow.addView(qualityLabel);
        quality=new Spinner(this);ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"480p · SD","720p · HD","1080p · Full HD"});quality.setAdapter(adapter);quality.setSelection(selectedHeight==480?0:selectedHeight==720?1:2);qualityRow.addView(quality,new LinearLayout.LayoutParams(0,dp(48),1));add(settings,qualityRow);
        quality.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int position,long id){int h=new int[]{480,720,1080}[position];if(h!=selectedHeight){selectedHeight=h;credentials.edit().putInt("output_height",h).apply();reconfigure();}}
            public void onNothingSelected(AdapterView<?> p){}
        });
        LinearLayout codecRow=row();codecRow.addView(text("Video biçimi",14,INK,true));codecMode=new Spinner(this);
        codecMode.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"H.264 + MJPEG · önerilen","Yalnızca MJPEG"}));codecMode.setSelection(preferAvc?0:1);
        codecRow.addView(codecMode,new LinearLayout.LayoutParams(0,dp(48),1));add(settings,codecRow);
        codecMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int position,long id){boolean next=position==0;if(next!=preferAvc){preferAvc=next;credentials.edit().putBoolean("prefer_avc",next).apply();reconfigure();notifyUser("Video biçimi değişti. Windows kamerayı kaldırıp yeniden ekleyin.");}}
            public void onNothingSelected(AdapterView<?> p){}
        });
        windowsMode.setOnCheckedChangeListener((b,enabled)->{
            if(windowsCompatible==enabled)return;windowsCompatible=enabled;
            boolean restart=active;if(restart)shutdown("Windows yayın modu değişti.");
            cameraId=UUID.randomUUID().toString();
            credentials.edit().putBoolean("windows_compatible",enabled).putString("id",cameraId).remove("trusted_peer").remove("trusted_scope").remove("onvif_profiles").commit();
            applyCompatibilityControls();showPassword=true;showCredentials();
            if(restart){autoArmed=true;beginWithPermission();}notifyUser("Windows eski kamerayı kaldırıp yeni profili ekleyin.");
        });
        LinearLayout opts=row();mirror=new Switch(this);mirror.setText("Ayna");mirror.setChecked(front);mirror.setTextColor(INK);mirror.setOnCheckedChangeListener((b,c)->{CaptureEngine e=engine;if(e!=null)e.mirror=c;});weighted(opts,mirror);gap(opts,12);
        rotateButton=button("Döndür 90°",false);rotateButton.setOnClickListener(v->{extraRotation=(extraRotation+90)%360;if(engine!=null)engine.extraRotation=extraRotation;rotateButton.setText("Döndür "+extraRotation+"°");});weighted(opts,rotateButton);add(settings,opts);
        space(settings,5);settingsHint=text("Yön ve çözünürlük değişince bilgisayarda kamera görüntüsünü yeniden açmanız gerekebilir.",12,MUTED,false);add(settings,settingsHint);add(cablePanel,settings);space(cablePanel,12);
        cameraSelection();applyCompatibilityControls();
        LinearLayout effects=card();add(effects,text("Görüntü efektleri",16,INK,true));space(effects,8);
        LinearLayout er=row();normalEffect=button("Normal",false);personEffect=button("Sadece kişi",false);weighted(er,normalEffect);gap(er,8);weighted(er,personEffect);add(effects,er);space(effects,6);
        LinearLayout er2=row();imageEffect=button("Resimli arka plan",false);grayEffect=button("Siyah beyaz",false);weighted(er2,imageEffect);gap(er2,8);weighted(er2,grayEffect);add(effects,er2);
        grayEffect.setOnClickListener(v->setEffect(BackgroundMask.GRAY));space(effects,6);chooseImage=button("Arka plan resmi seç",false);add(effects,chooseImage);
        normalEffect.setOnClickListener(v->setEffect(BackgroundMask.NORMAL));personEffect.setOnClickListener(v->setEffect(BackgroundMask.PERSON));imageEffect.setOnClickListener(v->{if(backgroundFile().isFile())setEffect(BackgroundMask.IMAGE);else pickImage();});chooseImage.setOnClickListener(v->pickImage());
        space(effects,6);effectStatus=text("",12,MUTED,false);add(effects,effectStatus);space(effects,4);add(effects,text("Kişi ayrımı telefonda çevrimdışı yapılır. Yapay zekâ maskesi kusursuz değildir; hassas ortamda fiziksel arka plan kullanın.",12,MUTED,false));add(cablePanel,effects);space(cablePanel,12);updateEffectUI();
        controlNote=text("",12,MUTED,false);add(cablePanel,controlNote);space(cablePanel,8);
        detailsButton=button("Bağlantı ve hesap bilgileri",false);detailsButton.setOnClickListener(v->{detailsTouched=true;detailsExpanded=!detailsExpanded;updateConnectionUI();});add(cablePanel,detailsButton);space(cablePanel,7);
        add(cablePanel,connectCard);connectCard.setVisibility(View.GONE);space(cablePanel,12);
        helpButton=button("Bağlantı yardımı",false);helpButton.setOnClickListener(v->help());add(root,helpButton);
        space(root,13);footer=text("Muhammed Yusuf OLGUN",12,MUTED,false);footer.setGravity(Gravity.CENTER);add(root,footer);
        controls();showCredentials();applyCompatibilityControls();
    }
    void bindPreviewTap(View view){
        GestureDetector detector=new GestureDetector(this,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(android.view.MotionEvent e){return true;}
            @Override public boolean onSingleTapConfirmed(android.view.MotionEvent e){view.performClick();return true;}
            @Override public boolean onDoubleTap(android.view.MotionEvent e){view.performClick();return true;}
        });
        view.setClickable(true);view.setContentDescription("Kamera görüntüsü; dokunarak tam ekranı aç veya kapat");
        view.setOnClickListener(v->toggleFullScreen());
        view.setOnTouchListener((v,event)->{detector.onTouchEvent(event);return true;});
    }
    void toggleFullScreen(){if(nativeOwned){notifyUser("Sistem kamera önizlemesini USB kamera bildiriminden açın.");return;}setFullScreen(!fullScreen);}
    @SuppressWarnings("deprecation")
    void setFullScreen(boolean value){
        if(fullScreen==value)return;
        fullScreen=value;
        if(value){
            fullScreenPanel=new FrameLayout(this);fullScreenPanel.setBackgroundColor(0xff000000);
            fullPreview=new ImageView(this);fullPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);fullScreenPanel.addView(fullPreview,new FrameLayout.LayoutParams(-1,-1));
            fullHint=text(visibleBitmap==null?"Kamera hazırlanıyor · Dokunarak geri dön":"Dokunarak geri dön",13,WHITE,false);
            fullHint.setGravity(Gravity.CENTER);fullHint.setPadding(dp(12),dp(10),dp(12),dp(10));fullHint.setBackground(bg(0x99000000,0,8));
            FrameLayout.LayoutParams hint=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);hint.bottomMargin=dp(20);fullScreenPanel.addView(fullHint,hint);
            if(visibleBitmap!=null)fullPreview.setImageBitmap(visibleBitmap);
            bindPreviewTap(fullScreenPanel);normalPanel.setVisibility(View.GONE);screen.addView(fullScreenPanel,new FrameLayout.LayoutParams(-1,-1));
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            if(Build.VERSION.SDK_INT>=30){WindowInsetsController controller=getWindow().getInsetsController();if(controller!=null){controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);controller.hide(WindowInsets.Type.systemBars());}}
            final TextView hintView=fullHint;ui.postDelayed(()->{if(fullScreen&&fullHint==hintView&&visibleBitmap!=null)hintView.setVisibility(View.GONE);},2500);
        }else{
            if(fullPreview!=null)fullPreview.setImageDrawable(null);
            if(fullScreenPanel!=null)screen.removeView(fullScreenPanel);fullScreenPanel=null;fullPreview=null;fullHint=null;
            normalPanel.setVisibility(View.VISIBLE);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            if(Build.VERSION.SDK_INT>=30){WindowInsetsController controller=getWindow().getInsetsController();if(controller!=null)controller.show(WindowInsets.Type.systemBars());}
            normalPanel.requestApplyInsets();
        }
    }
    @Override public void onBackPressed(){if(fullScreen)setFullScreen(false);else super.onBackPressed();}
    void requestPairing(){
        if(server!=null&&server.approvedAddress()!=null){
            new AlertDialog.Builder(this).setTitle("Yeni bilgisayar eşleştir").setMessage("Önceki bilgisayar izni kaldırılacak. 2 dakika boyunca yalnızca doğru hesapla ilk yerel bilgisayara izin verilecek. Kullanıcı adı ve parola aynı kalacak.").setPositiveButton("İzin ver",(d,w)->openPairWindow()).setNegativeButton("Vazgeç",null).show();
        }else openPairWindow();
    }
    void openPairWindow(){
        if(server==null){notifyUser("Önce çevrimdışı USB bağlantısı kurulmalı.");return;}
        if(pairingDialog!=null)pairingDialog.dismiss();
        server.armPairing();showPassword=true;showCredentials();refresh();notifyUser("Windows eşleştirmesi 2 dakika açık. Windows'ta kamerayı şimdi ekleyin.");
    }
    void addPreviewSize(){
        boolean landscape=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        cablePanel.addView(previewBox,new LinearLayout.LayoutParams(-1,dp(landscape?210:previewHeight())));
    }
    int previewHeight(){return portrait?340:230;}
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        previewBox.getLayoutParams().height=dp(c.orientation==Configuration.ORIENTATION_LANDSCAPE?210:previewHeight());previewBox.requestLayout();
        if(engine!=null)engine.displayDegrees=degrees();
    }
    void applyCompatibilityControls(){
        if(quality==null||codecMode==null||portraitButton==null||landscapeButton==null)return;
        boolean adjust=!windowsCompatible&&!nativeOwned;
        quality.setEnabled(adjust);codecMode.setEnabled(adjust);
        quality.setAlpha(adjust?1f:.45f);codecMode.setAlpha(adjust?1f:.45f);
        portraitButton.setEnabled(!nativeOwned);landscapeButton.setEnabled(!nativeOwned);
        portraitButton.setAlpha(nativeOwned?.45f:1f);landscapeButton.setAlpha(nativeOwned?.45f:1f);
    }
    void cameraSelection(){setButton(backButton,!front);setButton(frontButton,front);if(mirror!=null)mirror.setChecked(front);}
    void selectCamera(boolean value){if(front==value)return;front=value;credentials.edit().putBoolean("front_camera",front).apply();cameraSelection();reconfigure();}
    void selectOrientation(boolean value){if(portrait==value)return;portrait=value;credentials.edit().putBoolean("portrait_output",portrait).apply();setButton(portraitButton,portrait);setButton(landscapeButton,!portrait);if(previewBox!=null){previewBox.getLayoutParams().height=dp(getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE?210:previewHeight());previewBox.requestLayout();}reconfigure();}
    java.io.File backgroundFile(){return new java.io.File(getFilesDir(),"local_background.jpg");}
    void setEffect(int mode){if(effectMode==mode){if(mode==BackgroundMask.IMAGE)reconfigure();return;}effectMode=mode;credentials.edit().putInt("effect_mode",mode).apply();updateEffectUI();reconfigure();}
    void updateEffectUI(){
        setButton(normalEffect,effectMode==0);setButton(personEffect,effectMode==1);setButton(imageEffect,effectMode==2);setButton(grayEffect,effectMode==BackgroundMask.GRAY);
        effectStatus.setText(effectMode==0?"Normal görüntü":effectMode==1?"Sadece kişi · diğer alanlar siyah":effectMode==BackgroundMask.GRAY?"Siyah beyaz":"Resimli arka plan · yerel dosya");
        effectStatus.setTextColor(MUTED);
    }
    void pickImage(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);intent.addCategory(Intent.CATEGORY_OPENABLE);intent.setType("image/*");intent.putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        try{startActivityForResult(intent,37);}catch(ActivityNotFoundException e){notifyUser("Yerel dosya seçici bulunamadı.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent intent){
        super.onActivityResult(request,result,intent);
        if(request!=37||result!=RESULT_OK||intent==null||intent.getData()==null)return;
        Uri uri=intent.getData();java.io.File temp=new java.io.File(getFilesDir(),"local_background.tmp");
        Bitmap bitmap=null;
        try{
            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
            try(java.io.InputStream in=getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,o);}
            if(o.outWidth<=0||o.outHeight<=0)throw new java.io.IOException("Invalid image");
            o.inSampleSize=1;while(Math.max(o.outWidth,o.outHeight)/o.inSampleSize>1920)o.inSampleSize*=2;
            o.inJustDecodeBounds=false;
            try(java.io.InputStream in=getContentResolver().openInputStream(uri)){bitmap=BitmapFactory.decodeStream(in,null,o);}
            if(bitmap==null)throw new java.io.IOException("Invalid image");
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(temp)){if(!bitmap.compress(Bitmap.CompressFormat.JPEG,90,out))throw new java.io.IOException("Compression");out.getFD().sync();}
            if(!temp.renameTo(backgroundFile()))throw new java.io.IOException("Local file");
            setEffect(BackgroundMask.IMAGE);notifyUser("Arka plan resmi telefona kaydedildi.");
        }catch(Exception e){temp.delete();notifyUser("Arka plan resmi açılamadı. Yerel bir resim seçin.");}
        finally{if(bitmap!=null)bitmap.recycle();}
    }
    int degrees(){
        int r=getWindowManager().getDefaultDisplay().getRotation();
        return r==Surface.ROTATION_90?90:r==Surface.ROTATION_180?180:r==Surface.ROTATION_270?270:0;
    }
    void updateConnectionUI(){
        boolean usable=!nativeOwned;
        for(View v:new View[]{frontButton,backButton,rotateButton,mirror,windowsMode,normalEffect,personEffect,imageEffect,grayEffect,chooseImage}){
            v.setEnabled(usable);v.setAlpha(usable?1f:.45f);
        }
        applyCompatibilityControls();
        controlNote.setText(nativeOwned?"USB kamerası Android tarafından yönetiliyor. Sistem kamera bildiriminden desteklenen ayarları kullanın.":server==null?"Önizleme yalnızca telefondadır. USB üzerinden güvenli bağlantı hazır olduğunda otomatik yayın hazırlanır.":"Görüntü ayarları bu kablolu yayına uygulanır.");
        detailsButton.setVisibility(nativeOwned?View.GONE:View.VISIBLE);
        connectionDetails.setVisibility(!nativeOwned&&detailsExpanded?View.VISIBLE:View.GONE);
        detailsButton.setText(detailsExpanded?"Bağlantı bilgilerini gizle":"Bağlantı ve hesap bilgileri");
        armPair.setEnabled(server!=null);armPair.setAlpha(server!=null?1f:.45f);
    }
    void openUsbSettings(){
        // Publicly accessible Settings component where provided. No hidden API or privileged USB call.
        Intent i=new Intent().setClassName("com.android.settings","com.android.settings.Settings$UsbDetailsActivity");
        try{startActivity(i);}catch(Exception ignored){
            try{startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));}catch(Exception ignoredAgain){}
            notifyUser("USB bildiriminden USB tercihlerini açıp Web kamerasını etkinleştirin.");
        }
    }
    void openTetherSettings(){
        try{startActivity(new Intent("android.settings.TETHER_SETTINGS"));}catch(Exception e){
            try{startActivity(new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS));}catch(Exception ignored){notifyUser("Android Ayarlar → Bağlantılar → Mobil Erişim Noktası ve İnternet Paylaşımı.");}
        }
    }
    Intent usbState(){
        try{
            IntentFilter f=new IntentFilter(UsbPolicy.ACTION);
            return Build.VERSION.SDK_INT>=33?registerReceiver(null,f,Context.RECEIVER_NOT_EXPORTED):registerReceiver(null,f);
        }catch(Exception ignored){return null;}
    }
    static boolean usbFlag(Intent s,String flag){return s!=null&&s.getBooleanExtra(flag,false);}
    boolean systemCameraSelected(){Intent u=usbState();return UsbPolicy.systemOwnsCamera(usbFlag(u,"connected"),usbFlag(u,"uvc"));}

    // No Internet upstream when this app serves over a USB-tether interface.
    boolean offline(){
        try{
            android.net.wifi.WifiManager wm=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
            if(wm==null||wm.isWifiEnabled())return false;
            boolean airplane=android.provider.Settings.Global.getInt(getContentResolver(),android.provider.Settings.Global.AIRPLANE_MODE_ON,0)==1;
            if(!airplane&&getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)){
                if(Build.VERSION.SDK_INT<26)return false;
                android.telephony.TelephonyManager tm=(android.telephony.TelephonyManager)getSystemService(TELEPHONY_SERVICE);
                if(tm==null||tm.isDataEnabled())return false;
            }
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            if(cm==null)return false;
            for(Network n:cm.getAllNetworks()){
                NetworkCapabilities nc=cm.getNetworkCapabilities(n);LinkProperties lp=cm.getLinkProperties(n);
                if(nc==null||lp==null)return false;
                if(nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)||nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))return false;
            }
            return true;
        }catch(Exception ignored){return false;}
    }
    LocalNetwork findLocal(){
        Intent u=usbState();
        if(!UsbPolicy.tetherReady(usbFlag(u,"connected"),usbFlag(u,"configured"),usbFlag(u,"rndis"),usbFlag(u,"ncm"),usbFlag(u,"uvc"),offline()))return null;
        ArrayList<LocalNetwork> candidates=new ArrayList<>();
        try{
            // No fallback to a Wi-Fi, cellular, VPN, Ethernet host or unknown interface.
            Enumeration<NetworkInterface> all=NetworkInterface.getNetworkInterfaces();
            while(all!=null&&all.hasMoreElements()){
                NetworkInterface ni=all.nextElement();
                if(!UsbPolicy.interfaceName(ni.getName())||!ni.isUp()||ni.isLoopback())continue;
                for(InterfaceAddress ia:ni.getInterfaceAddresses()){
                    try{candidates.add(LocalNetwork.usb(ia.getAddress(),ia.getNetworkPrefixLength(),ni.getName()));}catch(IllegalArgumentException ignored){}
                }
            }
        }catch(Exception ignored){return null;}
        // Multiple possible gadget subnets are ambiguous. Fail closed.
        return candidates.size()==1?candidates.get(0):null;
    }
    String usbSummary(Intent s){
        if(s==null)return "USB durumu Android tarafından bildirilmedi. USB bildirimini kontrol edin.";
        if(!usbFlag(s,"connected"))return "● USB veri kablosu bekleniyor";
        if(usbFlag(s,"uvc"))return usbFlag(s,"configured")?"USB web kamerası hazır · Windows Kamera uygulamasını açın.":"USB web kamerası hazırlanıyor…";
        if(usbFlag(s,"rndis")||usbFlag(s,"ncm"))return "USB veri bağlantısı algılandı";
        return "USB bağlı. Android web kamerası henüz etkin değil; USB ayarlarını kontrol edin.";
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
        byte[] bytes=new byte[8];do{new java.security.SecureRandom().nextBytes(bytes);cameraPassword=DigestAuth.hex(bytes);}while(!CredentialRules.validPassword(cameraPassword));
        credentials.edit().remove("trusted_peer").remove("trusted_scope").apply();
        if(!LocalCredentials.write(credentials,cameraPassword))notifyUser("Güvenli parola deposu kullanılamadı; parola yalnızca bu oturum için geçerli.");
    }
    void showCredentials(){
        if(address!=null)address.setText("Windows kamerası: MYO-Cep-WebCam\nKullanıcı: "+cameraUsername+"\nParola: "+(showPassword?cameraPassword:"••••••••••••••••")+(boundNetwork==null?"":"\nYerel IP: "+boundNetwork.address.getHostAddress()));
    }
    void editCredentials(){
        LinearLayout fields=col();fields.setPadding(dp(20),dp(12),dp(20),0);
        add(fields,text("Windows kamera hesabı",14,INK,true));
        EditText user=new EditText(this);user.setSingleLine(true);user.setHint("Kullanıcı adı");user.setText(cameraUsername);
        user.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);add(fields,user);
        EditText pass=new EditText(this);pass.setSingleLine(true);pass.setHint("Yeni parola (boşsa değişmez)");pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);add(fields,pass);
        if(Build.VERSION.SDK_INT>=26){user.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);pass.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);pass.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);}
        add(fields,text("Kullanıcı adı: 3–32 harf/rakam, nokta, alt çizgi veya tire. Parola: 12–64 ASCII karakter; en az bir harf ve rakam. Değişiklikten sonra Windows'ta kamerayı yeniden eşleştirin.",12,MUTED,false));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Kamera hesabı").setView(fields).setPositiveButton("Kaydet",null).setNegativeButton("Vazgeç",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String u=user.getText().toString(),p=pass.getText().toString();if(p.isEmpty())p=cameraPassword;
            if(!CredentialRules.validUser(u)){user.setError("Geçerli kullanıcı adı girin");return;}
            if(!CredentialRules.validPassword(p)){pass.setError("12–64 karakter, harf ve rakam gerekli");return;}
            if(u.equals(cameraUsername)&&p.equals(cameraPassword)){dialog.dismiss();return;}
            boolean restart=active;if(restart)shutdown("Kamera hesabı değiştiriliyor.");
            if(!LocalCredentials.write(credentials,u,p)){notifyUser("Güvenli parola kaydı başarısız. Önceki hesap korundu.");if(restart){autoArmed=true;beginWithPermission();}return;}
            cameraUsername=u;cameraPassword=p;credentials.edit().remove("onvif_profiles").apply();
            showPassword=true;showCredentials();dialog.dismiss();if(restart){autoArmed=true;beginWithPermission();}notifyUser("Hesap güncellendi; Windows kamerasını yeniden eşleştirin.");
        }));dialog.show();
    }
    void beginWithPermission(){
        if(!visible||active||startingPermission||systemCameraSelected())return;
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            startingPermission=true;requestPermissions(new String[]{Manifest.permission.CAMERA},19);return;
        }
        begin();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){
        super.onRequestPermissionsResult(r,p,g);
        if(r==19){startingPermission=false;if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&visible){autoArmed=true;refresh();}else{autoArmed=false;notifyUser("Önizleme için kamera izni gerekli.");}}
    }
    void begin(){
        if(active||!visible||isFinishing()||systemCameraSelected())return;
        LocalNetwork net=findLocal();
        if(net!=null&&!net.equals(failedNetwork)){
            // Consent is never restored by IP alone: every cable session is independent.
            credentials.edit().remove("trusted_peer").remove("trusted_scope").apply();
            try{
                server=new NativeCameraServer(net,cameraId,cameraUsername,cameraPassword,new NativeCameraServer.Trust(){
                    public String known(){return null;}
                    public void save(String peer){}
                    public void clear(){credentials.edit().remove("trusted_scope").remove("trusted_peer").apply();}
                    public String profiles(){return credentials.getString("onvif_profiles","");}
                    public void profiles(String state){credentials.edit().putString("onvif_profiles",state).apply();}
                },this::showPairRequest,false);
                boundNetwork=net;failedNetwork=null;if(!detailsTouched)detailsExpanded=true;
            }catch(Exception e){server=null;boundNetwork=null;failedNetwork=net;notifyUser("USB yayını açılamadı. Telefonda önizleme devam ediyor.");}
        }
        active=true;reconfigure();showCredentials();controls();
    }
    void clearPreview(String message){
        preview.setImageDrawable(null);visibleBitmap=null;previewHint.setText(message);previewHint.setVisibility(View.VISIBLE);if(fullPreview!=null)fullPreview.setImageDrawable(null);if(fullHint!=null){fullHint.setText(message+" · Dokunarak geri dön");fullHint.setVisibility(View.VISIBLE);}
    }
    void retireEngine(){
        CaptureEngine old=engine;engine=null;
        if(old==null){if(active&&!retiring)startCapture();return;}
        retiring=true;old.close(()->ui.postDelayed(()->{retiring=false;if(active&&engine==null)startCapture();},350));
    }
    void reconfigure(){
        if(!active)return;
        long token=++generation;int h=windowsCompatible?480:selectedHeight;int longSide=windowsCompatible?640:Nv21.longSide(h);
        boolean p=portrait;if(server!=null){server.setCaptureEpoch(token,p?h:longSide,p?longSide:h);server.setCodec(token,!windowsCompatible&&preferAvc);}
        startTime=SystemClock.elapsedRealtime();lastPreview=0;lastFrameTime=0;frameWidth=0;frameHeight=0;frames=0;previousFrames=0;previousTime=startTime;
        clearPreview("Kamera hazırlanıyor…");info.setText("Kamera ayarları uygulanıyor…");updateEffectUI();retireEngine();
    }
    void startCapture(){
        if(!active||retiring||engine!=null||systemCameraSelected())return;
        final long token=generation;final NativeCameraServer local=server;
        engine=new CaptureEngine(this,front,windowsCompatible?480:selectedHeight,mirror.isChecked(),degrees(),portrait,effectMode,backgroundFile(),local!=null&&!windowsCompatible&&preferAvc,windowsCompatible,new CaptureEngine.Listener(){
            public void codec(boolean avc){if(generation==token&&local!=null)local.setCodec(token,avc);}
            public void avcConfig(RtpAvc.Config config){if(generation==token&&local!=null)local.publishAvcConfig(config,token);}
            public void avcFrame(RtpAvc frame){if(generation==token&&local!=null)local.publishAvc(frame,token);}
            public boolean keyFrameRequested(){return generation==token&&local!=null&&local.takeKeyRequest();}
            public void ready(int w,int h){ui.post(()->{if(generation==token&&active)info.setText("Kamera açıldı · görüntü hazırlanıyor");});}
            public void effectWarning(){ui.post(()->{if(generation==token&&active){effectStatus.setText("Kişi ayrımı çalışmadı; güvenlik için görüntü siyah.");effectStatus.setTextColor(RED);}});}
            public void frame(byte[] jpg,int w,int h){
                if(generation!=token)return;
                if(local!=null)local.publish(jpg,w,h,token);long now=SystemClock.elapsedRealtime();
                if(generation!=token)return;lastFrameTime=now;frameWidth=w;frameHeight=h;frames++;
                if(now-lastPreview<(fullScreen?80:100))return;
                lastPreview=now;
                BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=!fullScreen&&Math.max(w,h)>1200?2:1;
                Bitmap bm=BitmapFactory.decodeByteArray(jpg,0,jpg.length,options);if(bm==null)return;
                ui.post(()->{
                    if(generation!=token||!active){bm.recycle();return;}
                    previewHint.setVisibility(View.GONE);preview.setImageBitmap(bm);visibleBitmap=bm;if(fullPreview!=null){fullPreview.setImageBitmap(bm);if(fullHint!=null)fullHint.setVisibility(View.GONE);}
                });
            }
            public void error(String msg){ui.post(()->{if(generation==token&&active){autoArmed=false;stop(msg);notifyUser(msg);}});}
        });
        engine.extraRotation=extraRotation;engine.start();
    }
    void controls(){
        String label=nativeOwned?"Sistem kamera ayarları":active?"Kamerayı kapat":"Kamerayı aç";
        if(!label.contentEquals(start.getText())||start.getTag()==null){
            start.setText(label);start.setTag(label);
            start.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x20ffffff),bg(active?RED:BLUE,0,12),null));
            start.setTextColor(WHITE);
        }
        updateConnectionUI();
    }
    void shutdown(String reason){
        ++generation;active=false;
        NativeCameraServer s=server;server=null;boundNetwork=null;
        if(s!=null){lastDiagnostics=s.diagnostics();credentials.edit().putString("last_connection_log",lastDiagnostics).apply();s.close();}
        if(pendingPair!=null)pendingPair.finish(false);
        if(pairingDialog!=null)pairingDialog.dismiss();
        retireEngine();clearPreview("Kamera kapalı");
        info.setText(reason);showCredentials();
    }
    void stop(String reason){shutdown(reason);controls();refresh();}
    void refresh(){
        if(connection==null||status==null)return;
        Intent u=usbState();boolean system=UsbPolicy.systemOwnsCamera(usbFlag(u,"connected"),usbFlag(u,"uvc"));
        boolean ready=UsbPolicy.nativeCamera(usbFlag(u,"connected"),usbFlag(u,"configured"),usbFlag(u,"uvc"));
        if(system){
            if(active||server!=null)shutdown("Kamera Android sistemine devredildi.");
            nativeOwned=true;
            if(fullScreen)setFullScreen(false);
            usbStatus.setText(usbSummary(u));usbStatus.setTextColor(ready?GREEN:MUTED);
            status.setText(ready?"● USB KAMERA HAZIR":"● HAZIRLANIYOR");status.setTextColor(ready?GREEN:MUTED);
            clearPreview("Android USB kamera önizlemesi");info.setText("Görüntü için sistem USB kamera bildirimine dokunun.");
            controls();return;
        }
        if(nativeOwned){nativeOwned=false;autoArmed=!userPaused;failedNetwork=null;controls();}
        LocalNetwork net=findLocal();
        if(!Objects.equals(net,failedNetwork))failedNetwork=null;
        // Close a previous listener before opening a different transport or returning to local-only preview.
        if(active&&!Objects.equals(net,boundNetwork)&&!(boundNetwork==null&&net!=null&&net.equals(failedNetwork))){
            shutdown("USB bağlantısı değişti; önceki yayın kapatıldı.");
        }
        if(!active&&visible&&autoArmed&&!startingPermission){beginWithPermission();}
        String approved=server==null?null:server.approvedAddress();
        boolean tether=usbFlag(u,"rndis")||usbFlag(u,"ncm");
        usbStatus.setText(server!=null?(approved==null?"USB veri bağlantısı hazır · bilgisayar izni bekleniyor":"USB bağlantısı onaylandı"):(tether&&net==null?"USB yayını için Wi-Fi ve mobil veri kapalı olmalı; çevrimdışı USB adresi bekleniyor.":usbSummary(u)));
        usbStatus.setTextColor(server!=null?GREEN:MUTED);
        connection.setText(server!=null?"USB yerel adresi: "+boundNetwork.address.getHostAddress()+(approved==null?"\nWindows Kamera ara işlemine hazır":"\nOnaylanan bilgisayar: "+approved):"USB yayını kapalı · görüntü sadece telefonda");
        connection.setTextColor(server!=null?GREEN:MUTED);
        int seconds=server==null?0:server.pairingSeconds();
        pairingStatus.setText(server==null?"Eşleşme durumu: yayın kapalı":(seconds>0?"Eşleştirme izni açık: "+seconds+" sn\n":"")+server.detail);
        pairingStatus.setTextColor(seconds>0||approved!=null?GREEN:MUTED);
        videoStatus.setText(server==null?"Video bağlantısı: yayın kapalı":server.videoStatus());
        armPair.setText(seconds>0?"Eşleştirme açık · "+seconds+" sn":"Windows eşleştirmesine izin ver");
        if(active){
            long now=SystemClock.elapsedRealtime();
            if(!retiring&&now-startTime>12000&&(lastFrameTime==0||now-lastFrameTime>12000)){autoArmed=false;stop("Kamera görüntüsü alınamadı. Tekrar açın.");return;}
            boolean frameReady=lastFrameTime>0&&now-lastFrameTime<5000;
            status.setText(frameReady?(server==null?"● ÖNİZLEME":approved==null?"● USB HAZIR":"● BAĞLI"):"● BEKLENİYOR");status.setTextColor(frameReady?GREEN:MUTED);
            if(frameWidth>0&&now-previousTime>=990){
                long count=frames;double fps=(count-previousFrames)*1000d/(now-previousTime);previousFrames=count;previousTime=now;
                info.setText(frameWidth+" × "+frameHeight+" · "+String.format(Locale.US,"%.0f",fps)+" FPS · "+(server==null?"Yerel önizleme":server.count()+" video bağlantısı"));
            }
        }else{status.setText("● KAMERA KAPALI");status.setTextColor(MUTED);}
        controls();
    }
    void showDiagnostics(){
        LinearLayout panel=col();panel.setPadding(dp(16),dp(8),dp(16),dp(8));
        TextView explanation=text("Yalnızca işlem adları ve durum kodları; kullanıcı adı, parola ve görüntü kaydedilmez. İnternete gönderilmez.",12,MUTED,false);add(panel,explanation);
        ScrollView sc=new ScrollView(this);TextView log=text(server==null?lastDiagnostics:server.diagnostics(),12,INK,false);log.setTextIsSelectable(true);log.setTypeface(Typeface.MONOSPACE);sc.addView(log);
        panel.addView(sc,new LinearLayout.LayoutParams(-1,dp(320)));
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Yerel bağlantı günlüğü").setView(panel).setPositiveButton("Kapat",null).setNeutralButton("Yenile",null).setNegativeButton("Günlüğü kopyala",null).create();
        d.setOnShowListener(v->{
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(w->{log.setText(server==null?lastDiagnostics:server.diagnostics());sc.post(()->sc.fullScroll(View.FOCUS_DOWN));});
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(w->{android.content.ClipboardManager cb=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);cb.setPrimaryClip(android.content.ClipData.newPlainText("Cep-WebCam yerel bağlantı günlüğü",server==null?lastDiagnostics:server.diagnostics()));notifyUser("Yalnızca bağlantı günlüğü kopyalandı.");});
        });d.show();
        sc.post(()->sc.fullScroll(View.FOCUS_DOWN));
    }
    void notifyUser(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    void help(){
        new AlertDialog.Builder(this).setTitle("USB kamera bağlantısı").setMessage(
            "USB-C ↔ USB-C veya USB-C ↔ USB-A veri kablosu kullanın. Sadece şarj kablosu çalışmaz. Android USB bildiriminde Web kamerasını etkinleştirin; desteklenen cihazlar Windows tarafından otomatik tanınır.\n\n"+
            "Telefonunuz bu sistem özelliğini sunmuyorsa Wi-Fi ve mobil veriyi kapatın, Android bağlantı ayarlarında USB bağlantı paylaşımını açın. Uygulama uygun çevrimdışı bağlantıyı otomatik algılar. Windows 11 Kamera ara işleminde MYO-Cep-WebCam'i ekleyip telefondaki hesapla eşleştirin ve izin verin.\n\n"+
            "Telefonda görüntüye dokunarak büyütün, yeniden dokunarak küçültün. Dikey/yatay, kamera ve efekt ayarları yerel önizlemeye ve uygulamanın güvenli kablolu yayınına uygulanır. Android'in yerleşik kamera servisi bu özel görüntü ayarlarını kullanmaz. Bulut ve dış sunucu yoktur.")
            .setPositiveButton("Tamam",null).setNeutralButton("Bağlantı ayarları",(d,w)->openTetherSettings()).show();
    }
    @Override protected void onStart(){
        super.onStart();visible=true;autoArmed=!userPaused;
        try{
            IntentFilter f=new IntentFilter(UsbPolicy.ACTION);
            f.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED);f.addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION);
            if(Build.VERSION.SDK_INT>=33)registerReceiver(usbReceiver,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(usbReceiver,f);
            receiverRegistered=true;
        }catch(Exception ignored){}
        try{getContentResolver().registerContentObserver(android.provider.Settings.Global.getUriFor("mobile_data"),true,dataObserver);observerRegistered=true;}catch(Exception ignored){}
        ui.post(this::refresh);
    }
    @Override protected void onStop(){
        visible=false;autoArmed=false;
        if(receiverRegistered){unregisterReceiver(usbReceiver);receiverRegistered=false;}
        if(observerRegistered){getContentResolver().unregisterContentObserver(dataObserver);observerRegistered=false;}
        super.onStop();
        if(active)shutdown("Uygulama arka plana geçti; kamera güvenlik için kapatıldı.");
    }
    @Override protected void onDestroy(){visible=false;autoArmed=false;ui.removeCallbacks(tick);if(active)shutdown("Kamera kapatıldı.");super.onDestroy();}
}
