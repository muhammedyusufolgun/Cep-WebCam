package tr.olgun.cepwebcam;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.util.*;

public final class MainActivity extends Activity {
    final int BG=0xfff8fafc,WHITE=0xffffffff,INK=0xff0f172a,MUTED=0xff64748b,BLUE=0xff0284c7,LINE=0xffe2e8f0,DARK=0xff0b1220,GREEN=0xff15803d,RED=0xffb91c1c;
    Handler ui=new Handler(Looper.getMainLooper());
    LinearLayout root,cablePanel,previewSettings,effectsPanel;
    Button usbSettings,grayEffect,start,frontButton,backButton,rotateButton,helpButton,portraitButton,landscapeButton,normalEffect,personEffect,imageEffect,chooseImage;
    TextView controlNote,usbStatus,status,info,previewHint,footer,effectStatus,fullHint,screenHelp;
    Spinner quality;
    Switch mirror;
    FrameLayout previewBox,screen,fullScreenPanel;
    ScrollView normalPanel;
    ImageView preview,fullPreview;
    volatile boolean fullScreen;
    boolean front=false,portrait=false,retiring=false,active=false,startingPermission=false,visible=false,autoArmed=true,userPaused=false,receiverRegistered;
    SharedPreferences prefs;
    int effectMode=0,selectedHeight=720,extraRotation;
    volatile long generation;
    CaptureEngine engine;
    UsbPolicy.State usb=UsbPolicy.State.UNKNOWN;
    final UsbPolicy.SetupGate setupGate=new UsbPolicy.SetupGate();
    volatile long lastPreview,lastFrameTime;
    volatile int frameWidth,frameHeight;
    volatile long frames;
    long previousFrames,previousTime,startTime;
    Bitmap visibleBitmap;
    final Runnable autoSetup=()->{
        if(visible&&readUsbState()==UsbPolicy.State.SETUP_REQUIRED)openUsbSettings(true);
    };
    final BroadcastReceiver usbReceiver=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
        // A physical attachment releases our camera immediately, even before Settings is opened.
        if(UsbPolicy.ACTION.equals(i.getAction())){
            UsbPolicy.State state=classify(i);
            if(UsbPolicy.attached(state)&&active)shutdown("Kamera USB sistemine bırakıldı.");
            if(visible)refresh(state);
        }
    }};
    final Runnable tick=new Runnable(){public void run(){refresh();ui.postDelayed(this,800);}};
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        prefs=getSharedPreferences("local_camera",MODE_PRIVATE);
        removeLegacyState();
        front=prefs.getBoolean("front_camera",false);portrait=prefs.getBoolean("portrait_output",false);
        selectedHeight=prefs.getInt("output_height",720);if(selectedHeight!=480&&selectedHeight!=720&&selectedHeight!=1080)selectedHeight=720;
        effectMode=prefs.getInt("effect_mode",0);if(effectMode<0||effectMode>BackgroundMask.GRAY)effectMode=0;
        extraRotation=prefs.getInt("preview_rotation",0)%360;
        build();
        refresh();ui.postDelayed(tick,800);
    }
    void removeLegacyState(){
        // Keep only local preview preferences; never retain old connection account or diagnostic data.
        if(prefs.getBoolean("usb_only_cleaned",false))return;
        Set<String> keep=new HashSet<>(Arrays.asList("front_camera","portrait_output","output_height","effect_mode","preview_rotation"));
        SharedPreferences.Editor e=prefs.edit();
        for(String key:prefs.getAll().keySet())if(!keep.contains(key))e.remove(key);
        boolean saved=e.commit();
        try{
            java.security.KeyStore ks=java.security.KeyStore.getInstance("AndroidKeyStore");ks.load(null);
            if(ks.containsAlias("cepwebcam.local.password.v2"))ks.deleteEntry("cepwebcam.local.password.v2");
            if(saved)prefs.edit().putBoolean("usb_only_cleaned",true).commit();
        }catch(Exception ignored){/* Retry on next launch; previous encrypted value was already removed. */}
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
        TextView subtitle=text("Type-C kablo ile bilgisayar kamerası",13,MUTED,false);subtitle.setGravity(Gravity.CENTER);add(header,subtitle);
        add(root,header);space(root,13);
        LinearLayout statusCard=card();
        LinearLayout sr=row();status=text("● HAZIR",12,MUTED,true);sr.addView(status,new LinearLayout.LayoutParams(0,-2,1));usbSettings=button("USB ayarları",false);usbSettings.setOnClickListener(v->openUsbSettings(false));sr.addView(usbSettings,new LinearLayout.LayoutParams(-2,-2));add(statusCard,sr);
        space(statusCard,6);usbStatus=text("USB bağlantısı kontrol ediliyor…",13,MUTED,false);add(statusCard,usbStatus);add(root,statusCard);space(root,12);
        cablePanel=col();add(root,cablePanel);
        previewBox=new FrameLayout(this);previewBox.setBackground(bg(DARK,0,14));previewBox.setClipToOutline(true);
        preview=new ImageView(this);preview.setScaleType(ImageView.ScaleType.FIT_CENTER);previewBox.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout placeholder=col();placeholder.setGravity(Gravity.CENTER);
        previewHint=text("Kamera kapalı",17,0xffcbd5e1,true);previewHint.setGravity(Gravity.CENTER);
        placeholder.addView(previewHint);
        previewBox.addView(placeholder,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        addPreviewSize();
        // One gesture on the actual preview; no Activity restart.
        bindPreviewTap(previewBox);
        screenHelp=text("Büyütmek veya küçültmek için görüntüye dokunun",12,MUTED,false);screenHelp.setGravity(Gravity.CENTER);screenHelp.setPadding(0,dp(6),0,0);add(cablePanel,screenHelp);
        space(cablePanel,9);
        info=text("Telefon önizlemesi",12,MUTED,false);add(cablePanel,info);space(cablePanel,13);
        start=button("Önizlemeyi aç",true);start.setMinHeight(dp(48));start.setTextSize(16);start.setOnClickListener(v->{
            if(UsbPolicy.attached(usb)){openUsbSettings(false);return;}
            if(active){userPaused=true;autoArmed=false;stop("Telefon önizlemesi durduruldu.");}
            else{userPaused=false;autoArmed=true;beginWithPermission();}
        });add(cablePanel,start);space(cablePanel,12);
        LinearLayout settings=card();previewSettings=settings;add(settings,text("Telefon önizleme ayarları",16,INK,true));space(settings,9);
        LinearLayout cameras=row();backButton=button("Arka kamera",true);frontButton=button("Ön kamera",false);
        backButton.setOnClickListener(v->selectCamera(false));frontButton.setOnClickListener(v->selectCamera(true));weighted(cameras,backButton);gap(cameras,8);weighted(cameras,frontButton);add(settings,cameras);space(settings,9);
        LinearLayout direction=row();portraitButton=button("Dikey",portrait);landscapeButton=button("Yatay",!portrait);
        portraitButton.setOnClickListener(v->selectOrientation(true));landscapeButton.setOnClickListener(v->selectOrientation(false));weighted(direction,portraitButton);gap(direction,8);weighted(direction,landscapeButton);add(settings,direction);space(settings,7);
        LinearLayout qualityRow=row();TextView qualityLabel=text("Çözünürlük",14,INK,true);qualityRow.addView(qualityLabel);
        quality=new Spinner(this);ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"480p · SD","720p · HD","1080p · Full HD"});quality.setAdapter(adapter);
        quality.setSelection(selectedHeight==480?0:selectedHeight==720?1:2);
        qualityRow.addView(quality,new LinearLayout.LayoutParams(0,dp(48),1));add(settings,qualityRow);
        quality.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int position,long id){int h=new int[]{480,720,1080}[position];if(h!=selectedHeight){selectedHeight=h;prefs.edit().putInt("output_height",h).apply();reconfigure();}}
            public void onNothingSelected(AdapterView<?> p){}
        });
        LinearLayout opts=row();mirror=new Switch(this);mirror.setText("Ayna");mirror.setChecked(front);mirror.setTextColor(INK);mirror.setOnCheckedChangeListener((b,c)->{CaptureEngine e=engine;if(e!=null)e.mirror=c;});weighted(opts,mirror);gap(opts,12);
        rotateButton=button("Döndür "+extraRotation+"°",false);rotateButton.setOnClickListener(v->{extraRotation=(extraRotation+90)%360;prefs.edit().putInt("preview_rotation",extraRotation).apply();if(engine!=null)engine.extraRotation=extraRotation;rotateButton.setText("Döndür "+extraRotation+"°");});weighted(opts,rotateButton);add(settings,opts);
        add(cablePanel,settings);space(cablePanel,12);cameraSelection();
        LinearLayout effects=card();effectsPanel=effects;add(effects,text("Telefon önizleme efektleri",16,INK,true));space(effects,8);
        LinearLayout er=row();normalEffect=button("Normal",false);personEffect=button("Sadece kişi",false);weighted(er,normalEffect);gap(er,8);weighted(er,personEffect);add(effects,er);space(effects,6);
        LinearLayout er2=row();imageEffect=button("Resimli arka plan",false);grayEffect=button("Siyah beyaz",false);weighted(er2,imageEffect);gap(er2,8);weighted(er2,grayEffect);add(effects,er2);
        grayEffect.setOnClickListener(v->setEffect(BackgroundMask.GRAY));space(effects,6);chooseImage=button("Arka plan resmi seç",false);add(effects,chooseImage);
        normalEffect.setOnClickListener(v->setEffect(BackgroundMask.NORMAL));personEffect.setOnClickListener(v->setEffect(BackgroundMask.PERSON));imageEffect.setOnClickListener(v->{if(backgroundFile().isFile())setEffect(BackgroundMask.IMAGE);else pickImage();});chooseImage.setOnClickListener(v->pickImage());
        space(effects,6);effectStatus=text("",12,MUTED,false);add(effects,effectStatus);space(effects,4);add(effects,text("Kişi ayrımı telefonda çevrimdışı yapılır. Yapay zekâ maskesi kusursuz değildir; hassas ortamda fiziksel arka plan kullanın.",12,MUTED,false));add(cablePanel,effects);space(cablePanel,12);updateEffectUI();
        controlNote=text("",12,MUTED,false);add(cablePanel,controlNote);space(cablePanel,10);
        helpButton=button("Type-C bağlantı yardımı",false);helpButton.setOnClickListener(v->help());add(root,helpButton);
        space(root,13);footer=text("Muhammed Yusuf OLGUN",12,MUTED,false);footer.setGravity(Gravity.CENTER);add(root,footer);
        controls();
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
    void toggleFullScreen(){if(UsbPolicy.attached(usb)){notifyUser("Windows görüntüsü ve telefon önizlemesi için Android USB kamera bildirimini kullanın.");return;}setFullScreen(!fullScreen);}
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
    void cameraSelection(){setButton(backButton,!front);setButton(frontButton,front);if(mirror!=null)mirror.setChecked(front);}
    void selectCamera(boolean value){if(front==value)return;front=value;prefs.edit().putBoolean("front_camera",front).apply();cameraSelection();reconfigure();}
    void selectOrientation(boolean value){if(portrait==value)return;portrait=value;prefs.edit().putBoolean("portrait_output",portrait).apply();setButton(portraitButton,portrait);setButton(landscapeButton,!portrait);if(previewBox!=null){previewBox.getLayoutParams().height=dp(getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE?210:previewHeight());previewBox.requestLayout();}reconfigure();}
    java.io.File backgroundFile(){return new java.io.File(getFilesDir(),"local_background.jpg");}
    void setEffect(int mode){if(effectMode==mode){if(mode==BackgroundMask.IMAGE)reconfigure();return;}effectMode=mode;prefs.edit().putInt("effect_mode",mode).apply();updateEffectUI();reconfigure();}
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
    UsbPolicy.State classify(Intent i){
        return UsbPolicy.classify(i!=null,i!=null&&i.getBooleanExtra("connected",false),
            i!=null&&i.getBooleanExtra("configured",false),i!=null&&i.getBooleanExtra("uvc",false));
    }
    UsbPolicy.State readUsbState(){
        try{
            IntentFilter f=new IntentFilter(UsbPolicy.ACTION);
            Intent i=Build.VERSION.SDK_INT>=33?registerReceiver(null,f,Context.RECEIVER_NOT_EXPORTED):registerReceiver(null,f);
            return classify(i);
        }catch(Exception ignored){return UsbPolicy.State.UNKNOWN;}
    }
    void openUsbSettings(boolean automatic){
        setupGate.manualOffer();ui.removeCallbacks(autoSetup);
        if(active)shutdown("Android USB ayarları açılıyor.");
        // No privileged USB call, root, hidden API reflection or security bypass.
        try{
            Intent i=new Intent().setClassName("com.android.settings","com.android.settings.Settings$UsbDetailsActivity");
            startActivity(i);
        }catch(Exception ignored){
            if(!automatic){
                try{startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));}catch(Exception ignoredAgain){}
            }
            notifyUser("Bildirim panelindeki USB bildirimine dokunun; Web kamerası seçeneğini etkinleştirin.");
        }
    }
    void beginWithPermission(){
        if(!visible||active||startingPermission||!UsbPolicy.previewAllowed(readUsbState()))return;
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            startingPermission=true;requestPermissions(new String[]{Manifest.permission.CAMERA},19);return;
        }
        begin();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){
        super.onRequestPermissionsResult(r,p,g);
        if(r==19){startingPermission=false;if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&visible){autoArmed=true;begin();refresh();}else{autoArmed=false;userPaused=true;notifyUser("Telefon önizlemesi için kamera izni gerekli.");}}
    }
    void begin(){
        if(active||!visible||isFinishing()||!UsbPolicy.previewAllowed(readUsbState()))return;
        active=true;reconfigure();controls();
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
        ++generation;
        startTime=SystemClock.elapsedRealtime();lastPreview=0;lastFrameTime=0;frameWidth=0;frameHeight=0;frames=0;previousFrames=0;previousTime=startTime;
        clearPreview("Kamera hazırlanıyor…");info.setText("Kamera ayarları uygulanıyor…");updateEffectUI();retireEngine();
    }
    void startCapture(){
        if(!active||retiring||engine!=null||!UsbPolicy.previewAllowed(readUsbState()))return;
        final long token=generation;
        engine=new CaptureEngine(this,front,selectedHeight,mirror.isChecked(),degrees(),portrait,effectMode,backgroundFile(),new CaptureEngine.Listener(){
            public void ready(int w,int h){ui.post(()->{if(generation==token&&active)info.setText("Kamera açıldı · görüntü hazırlanıyor");});}
            public void effectWarning(){ui.post(()->{if(generation==token&&active){effectStatus.setText("Kişi ayrımı çalışmadı; güvenlik için görüntü siyah.");effectStatus.setTextColor(RED);}});}
            public void frame(byte[] jpg,int w,int h){
                if(generation!=token)return;
                long now=SystemClock.elapsedRealtime();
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
            public void error(String msg){ui.post(()->{if(generation==token&&active){autoArmed=false;userPaused=true;stop(msg);notifyUser(msg);}});}
        });
        engine.extraRotation=extraRotation;engine.start();
    }
    void controls(){
        boolean local=!UsbPolicy.attached(usb);
        start.setVisibility(local?View.VISIBLE:View.GONE);screenHelp.setVisibility(local?View.VISIBLE:View.GONE);
        String label=active?"Önizlemeyi kapat":"Önizlemeyi aç";
        if(!label.contentEquals(start.getText())||start.getTag()==null){
            start.setText(label);start.setTag(label);
            start.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x20ffffff),bg(active?RED:BLUE,0,12),null));start.setTextColor(WHITE);
        }
        usbSettings.setText(usb==UsbPolicy.State.READY?"USB ayarları":"USB kamerayı aç");
        previewSettings.setVisibility(local?View.VISIBLE:View.GONE);effectsPanel.setVisibility(local?View.VISIBLE:View.GONE);
        controlNote.setText(local?"Bu ayarlar yalnızca telefondaki önizlemeye uygulanır. USB kamera çalışırken görüntüyü Android yönetir.":"Windows’a giden görüntüyü Android’in USB kamera servisi yönetir. Telefonun ön/arka kamera seçenekleri için sistem USB kamera bildirimini açın.");
    }
    void shutdown(String reason){
        ++generation;active=false;retireEngine();
        clearPreview("Kamera kapalı");info.setText(reason);
    }
    void stop(String reason){shutdown(reason);controls();refresh();}
    void refresh(){
        refresh(readUsbState());
    }
    void refresh(UsbPolicy.State next){
        if(status==null)return;
        UsbPolicy.State previous=usb;
        usb=next;long time=SystemClock.elapsedRealtime();setupGate.observe(next,time);
        if(UsbPolicy.attached(next)){
            if(active)shutdown("Telefon önizlemesi USB kamera için kapatıldı.");
            if(fullScreen)setFullScreen(false);
            if(next==UsbPolicy.State.READY){
                status.setText("● USB KAMERA HAZIR");status.setTextColor(GREEN);
                usbStatus.setText("Windows Kamera uygulamasında telefonun USB kamerasını seçin.");
                clearPreview("Sistem USB kamerası");
                info.setText("Android USB işlevi hazır. Windows görüntüsünü ayrıca kontrol edin.");
            }else if(next==UsbPolicy.State.NEGOTIATING){
                status.setText("● USB HAZIRLANIYOR");status.setTextColor(MUTED);
                usbStatus.setText("Telefonun USB kamerası yapılandırılıyor…");
                clearPreview("USB kamera hazırlanıyor");info.setText("Windows’un cihazı tanımasını bekleyin.");
            }else{
                status.setText("● USB BAĞLI");status.setTextColor(MUTED);
                usbStatus.setText("Android USB tercihinden Web kamerası etkinleştirilmelidir.");
                clearPreview("USB kamera bekleniyor");info.setText("USB kamera desteği telefonun sistem yazılımına bağlıdır.");
                if(setupGate.shouldOffer(next,visible,retiring||startingPermission)){
                    ui.removeCallbacks(autoSetup);ui.postDelayed(autoSetup,700);
                }
            }
            usbStatus.setTextColor(next==UsbPolicy.State.READY?GREEN:MUTED);
            controls();return;
        }
        ui.removeCallbacks(autoSetup);
        usbStatus.setText(next==UsbPolicy.State.UNKNOWN?"USB durumu doğrulanamadı. Type-C veri kablosu ve sistem USB bildirimini kontrol edin.":"Type-C veri kablosunu bilgisayara bağlayın.");
        usbStatus.setTextColor(MUTED);
        if(UsbPolicy.attached(previous)&&!active){clearPreview("Kamera kapalı");info.setText("USB bağlantısı sona erdi.");}
        if(!active&&visible&&autoArmed&&!startingPermission&&UsbPolicy.previewAutoStart(next)&&setupGate.stableDetached(time))beginWithPermission();
        if(active){
            long now=SystemClock.elapsedRealtime();
            if(!retiring&&now-startTime>12000&&(lastFrameTime==0||now-lastFrameTime>12000)){
                autoArmed=false;userPaused=true;stop("Kamera görüntüsü alınamadı. Önizlemeyi yeniden açın.");return;
            }
            boolean frameReady=lastFrameTime>0&&now-lastFrameTime<5000;
            status.setText(frameReady?"● YEREL ÖNİZLEME":"● HAZIRLANIYOR");status.setTextColor(frameReady?GREEN:MUTED);
            if(frameWidth>0&&now-previousTime>=790){
                long count=frames;double fps=(count-previousFrames)*1000d/(now-previousTime);previousFrames=count;previousTime=now;
                info.setText(frameWidth+" × "+frameHeight+" · "+String.format(Locale.US,"%.0f",fps)+" FPS · Yalnızca telefon");
            }
        }else{status.setText("● USB BEKLENİYOR");status.setTextColor(MUTED);}
        controls();
    }
    void notifyUser(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    void help(){
        new AlertDialog.Builder(this).setTitle("Type-C · Tak ve çalıştır").setMessage(
            "1. USB-C ↔ USB-C veya USB-C ↔ USB-A veri kablosu kullanın. Şarj için üretilmiş kablo yeterli değildir.\n\n"+
            "2. Telefonu güvenilir bilgisayara bağlayın ve USB kamera sistemde etkinse Windows’un otomatik tanımasını bekleyin. İlk kullanımda Android’in USB bildiriminde Web kamerası seçmeniz gerekebilir. Uygulama bu ayarlara yönlendirir.\n\n"+
            "3. Windows Kamera uygulamasını açın. Kamera değiştir simgesinden telefonun kamerasını seçin. Windows 11 Ayarlar → Bluetooth ve cihazlar → Kameralar → Bağlı kameralar bölümünde de görünebilir. Kamera ara işlemi gerekmez.\n\n"+
            "4. Görünmüyorsa veri kablosunu/USB portunu değiştirin ve telefonun USB tercihlerini kontrol edin. Web kamerası seçeneği yoksa üreticinin yazılımı doğrudan USB kamerayı desteklemiyor olabilir. Normal uygulama bunu etkinleştiremez.\n\n"+
            "5. Kamera adı ve sistem önizlemesi telefon üreticisine bağlıdır. Yerel önizleme ayarları Windows görüntüsünü değiştirmez. Bitirmek için USB kamera işlevini kapatın veya kabloyu çıkarın.")
            .setPositiveButton("Tamam",null).setNeutralButton("USB ayarları",(d,w)->openUsbSettings(false)).show();
    }
    @Override protected void onStart(){
        super.onStart();visible=true;autoArmed=!userPaused;
        try{
            IntentFilter f=new IntentFilter(UsbPolicy.ACTION);
            if(Build.VERSION.SDK_INT>=33)registerReceiver(usbReceiver,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(usbReceiver,f);
            receiverRegistered=true;
        }catch(Exception ignored){}
        ui.post(this::refresh);
    }
    @Override protected void onStop(){
        visible=false;autoArmed=false;ui.removeCallbacks(autoSetup);
        if(receiverRegistered){unregisterReceiver(usbReceiver);receiverRegistered=false;}
        super.onStop();
        if(active)shutdown("Uygulama arka plana geçti; telefon önizlemesi kapatıldı.");
    }
    @Override protected void onDestroy(){
        visible=false;autoArmed=false;ui.removeCallbacks(tick);ui.removeCallbacks(autoSetup);if(active)shutdown("Kamera kapatıldı.");super.onDestroy();
    }
}
