package local.castify;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.projection.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import static android.R.color.*;

public class Main extends Activity {
    private LinearLayout column;
    private boolean dark;
    private int ink, primary, surface, container;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String state = "";
    private boolean web, audio;
    private Nearby nearby;
    private String selected;

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
    private int tone(int light, int night) { return getColor(dark ? night : light); }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private TextView label(LinearLayout parent, String value, int size, int color, boolean strong, int gap) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create(Typeface.SANS_SERIF, strong ? 700 : 400, false));
        text.setPadding(0, dp(gap), 0, 0);
        parent.addView(text);
        return text;
    }

    private LinearLayout panel(int color, int radius, int gap) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(22),dp(18),dp(22),dp(18));
        card.setBackground(shape(color, radius));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1,-2);
        layout.topMargin = dp(gap);
        column.addView(card,layout);
        return card;
    }

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            web = saved.getBoolean("web");
            audio = saved.getBoolean("audio");
            selected = saved.getString("selected");
        }
        dark = getResources().getConfiguration().isNightModeActive();
        ink = tone(system_neutral1_900,system_neutral1_50);
        primary = tone(system_accent1_600,system_accent1_200);
        surface = tone(system_neutral2_100,system_neutral2_800);
        container = tone(system_accent1_100,system_accent1_800);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().getInsetsController().setSystemBarsAppearance(dark ? 0 : 24,24);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(tone(system_neutral1_10,system_neutral1_900));
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return insets;
        });
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(22),dp(20),dp(22),dp(28));
        scroll.addView(column,new FrameLayout.LayoutParams(Math.min(getResources().getDisplayMetrics().widthPixels,dp(580)),-2,Gravity.CENTER_HORIZONTAL));
        setContentView(scroll);
    }

    protected void onResume() { super.onResume(); update(); }
    protected void onPause() {
        handler.removeCallbacksAndMessages(null);
        if (nearby != null) nearby.close();
        state = "";
        super.onPause();
    }

    private void update() {
        Receiver session = Mirror.active;
        boolean live = session != null && session.paired;
        boolean wifi = Mirror.wifi(this) != null;
        String key = session == null ? String.valueOf(wifi) : session.pin + live;
        if (!state.equals(key)) {
            state = key;
            render(session,live,wifi);
        }
        handler.postDelayed(this::update,800);
    }

    private void render(Receiver session, boolean live, boolean wifi) {
        if (nearby != null) nearby.close();
        column.removeAllViews();
        label(column,"Castify",44,ink,true,0).setAccessibilityHeading(true);
        LinearLayout hero = panel(container,40,20);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.relay);
        logo.setColorFilter(tone(system_accent1_100,system_accent1_800));
        logo.setBackground(shape(primary,live ? 48 : 30));
        logo.setRotation(live ? 0 : -8);
        hero.addView(logo,new LinearLayout.LayoutParams(dp(96),dp(96)));
        String title = live ? "Sharing your screen" : session != null ? "Pair your TV" : wifi ? "Ready to cast" : "Connect to Wi-Fi";
        label(hero,title,26,ink,true,14).setGravity(Gravity.CENTER);
        label(hero,live ? (session.audio ? "Screen and app audio" : "Screen only") : session != null ? "Enter this code on your TV" : "Android TV  •  Google TV",16,ink,false,4);
        if (session != null && !live) label(hero,session.pin,38,primary,true,6).setLetterSpacing(.12f);
        if (session == null) {
            if (wifi) {
                LinearLayout list = panel(surface,28,12);
                label(list,"Nearby TVs",20,ink,true,0);
                nearby = new Nearby(this,list,ip -> { selected = ip; begin(ip == null); });
                Button refresh = new Button(this);
                refresh.setText("Refresh TVs");
                refresh.setOnClickListener(view -> state = "");
                column.addView(refresh);
            }
            Switch sound = new Switch(this);
            sound.setText("Share app audio");
            sound.setTextSize(17);
            sound.setTextColor(ink);
            sound.setMinHeight(dp(56));
            sound.setChecked(audio);
            sound.setOnCheckedChangeListener((view, checked) -> audio = checked);
            column.addView(sound);
            label(column,"Supported media and games only. Android asks for microphone permission. Castify does not record your microphone.",14,ink,false,0);
        }
        Button action = new Button(this);
        action.setAllCaps(false);
        action.setText(session != null ? "Stop sharing" : wifi ? "Cast to TV" : "Open Wi-Fi settings");
        action.setTextSize(19);
        action.setTextColor(tone(system_accent1_0,system_accent1_900));
        action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),shape(primary,60),null));
        action.setMinHeight(dp(68));
        action.setOnClickListener(view -> {
            if (session != null) stopService(new Intent(this,Mirror.class));
            else if (!wifi) startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));
            else { selected = null; begin(false); }
        });
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1,-2);
        layout.topMargin = dp(14);
        column.addView(action,layout);
        if (session == null && wifi) {
            Button browser = new Button(this);
            browser.setAllCaps(false);
            browser.setText("Web Cast");
            browser.setTextColor(primary);
            browser.setMinHeight(dp(56));
            browser.setBackground(shape(surface,32));
            browser.setOnClickListener(view -> { selected = null; begin(true); });
            column.addView(browser,new LinearLayout.LayoutParams(layout));
        }
        LinearLayout steps = panel(surface,28,22);
        if (live) {
            label(steps,"On your TV",19,ink,true,0);
            label(steps,"Keep your Pixel unlocked. Protected video may appear black. Some apps block audio sharing.",16,ink,false,6);
        } else if (session != null && !session.web) {
            label(steps,"Open Castify TV",19,ink,true,0);
            label(steps,"Select your phone on the TV or enter this address manually. Pair within five minutes.",16,ink,false,6);
            label(steps,session.address.substring(7).split(":")[0],22,primary,true,8);
        } else if (session != null) {
            label(steps,"Open in your TV’s browser",18,ink,true,0);
            label(steps,session.address,20,primary,true,6).setTextIsSelectable(true);
            label(steps,"Type the address into the address bar. Pair within five minutes.",16,ink,false,8);
        } else {
            label(steps,"Connect your TV",19,ink,true,0);
            label(steps,"Install Castify TV on Android TV or Google TV. Join the same Wi-Fi and choose Cast to TV. For other TVs with a browser, choose Web Cast.",16,ink,false,8);
        }
        label(column,"Use trusted Wi-Fi only. Screen and audio travel over an unencrypted local connection.",14,ink,false,16);
        hero.setScaleX(.95f);
        hero.setScaleY(.95f);
        hero.animate().scaleX(1).scaleY(1).setInterpolator(new android.view.animation.OvershootInterpolator()).setDuration(380).start();
    }

    protected void onSaveInstanceState(Bundle saved) {
        saved.putBoolean("web",web);
        saved.putBoolean("audio",audio);
        saved.putString("selected",selected);
        super.onSaveInstanceState(saved);
    }

    private void begin(boolean browser) {
        web = browser;
        if (audio && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != 0) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},2);
            return;
        }
        startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),1);
    }

    public void onRequestPermissionsResult(int request,String[] permissions,int[] grants) {
        super.onRequestPermissionsResult(request,permissions,grants);
        if (request != 2) return;
        if (grants.length > 0 && grants[0] == 0) begin(web);
        else {
            audio = false;
            state = "";
            Toast.makeText(this,"Audio disabled. Tap cast again to share your screen.",Toast.LENGTH_LONG).show();
        }
    }

    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request == 1 && result == RESULT_OK && data != null)
            startForegroundService(new Intent(this,Mirror.class).putExtra("consent",data).putExtra("web",web).putExtra("audio",audio).putExtra("selected",selected));
    }
}
