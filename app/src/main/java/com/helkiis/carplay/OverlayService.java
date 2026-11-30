package com.helkiis.carplay;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

/**
 * Tourne en fond :
 *  - affiche le bel écran « En attente de l'iPhone » PAR-DESSUS l'appli CarPlay (CarLetter),
 *    qui elle se connecte en dessous sans qu'on voie son interface ;
 *  - l'enlève quand l'iPhone est connecté (après un petit délai, le temps que CarPlay s'affiche) ;
 *  - le remet si l'iPhone se déconnecte ;
 *  - affiche une barre de volume façon iOS quand on monte / baisse le son.
 */
public class OverlayService extends Service {

    static final String ACTION_AFFICHER = "afficher";
    static final String ACTION_MASQUER = "masquer";
    private static final String CANAL = "carplay";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private AudioManager audio;
    private SharedPreferences prefs;

    private View ecran;            // l'écran d'attente
    private TextView titre, sousTitre;
    private View anneau;
    private AnimatorSet pulsation;

    private View barreVolume;      // la pilule de volume
    private View remplissage;
    private TextView iconeVolume;
    private int largeurBarre;

    private boolean iphoneConnecte = false;

    // ---------------------------------------------------------------- démarrage

    static boolean peutAfficher(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        passerEnPremierPlan();

        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        f.addAction("android.media.VOLUME_CHANGED_ACTION");
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(receiver, f);
        } catch (Exception ignored) { }
    }

    private void passerEnPremierPlan() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CANAL, "Accueil CarPlay", NotificationManager.IMPORTANCE_MIN));
            b = new Notification.Builder(this, CANAL);
        } else {
            b = new Notification.Builder(this);
        }
        Notification n = b.setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("Accueil CarPlay actif").build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(1, n);
        } catch (Exception ignored) { }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_MASQUER.equals(action)) masquerEcran(false);
        else if (ACTION_AFFICHER.equals(action)) {
            if (intent.getBooleanExtra("iphone", false)) iphoneConnecte = true;
            afficherEcran();
            if (iphoneConnecte) programmerDisparition();
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        try { unregisterReceiver(receiver); } catch (Exception ignored) { }
        masquerEcran(true);
        cacherVolume.run();
        super.onDestroy();
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private WindowManager.LayoutParams params(int w, int h, boolean touchable) {
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        int fl = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (!touchable) fl |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        return new WindowManager.LayoutParams(w, h, type, fl, PixelFormat.TRANSLUCENT);
    }

    // ---------------------------------------------------------------- écran d'attente

    private void afficherEcran() {
        if (!peutAfficher(this)) return;
        handler.removeCallbacks(disparition);
        if (ecran == null) {
            ecran = construireEcran();
            WindowManager.LayoutParams lp = params(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT, true);
            ecran.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            try { wm.addView(ecran, lp); } catch (Exception e) { ecran = null; return; }
        }
        ecran.animate().cancel();
        ecran.setAlpha(1f);
        majTextes();
        demarrerPulsation();
    }

    private void majTextes() {
        if (titre == null) return;
        if (iphoneConnecte) {
            titre.setText("Connexion à l'iPhone…");
            sousTitre.setText("CarPlay arrive");
        } else {
            titre.setText("En attente de l'iPhone");
            sousTitre.setText("Active le Bluetooth de ton iPhone");
        }
    }

    private void masquerEcran(boolean direct) {
        handler.removeCallbacks(disparition);
        final View v = ecran;
        if (v == null) return;
        ecran = null;
        if (pulsation != null) pulsation.cancel();
        Runnable retirer = new Runnable() {
            @Override public void run() { try { wm.removeView(v); } catch (Exception ignored) { } }
        };
        if (direct) retirer.run();
        else v.animate().alpha(0f).setDuration(450).withEndAction(retirer).start();
    }

    private void programmerDisparition() {
        handler.removeCallbacks(disparition);
        handler.postDelayed(disparition, prefs.getInt(MainActivity.KEY_DELAI, 6) * 1000L);
    }

    private final Runnable disparition = new Runnable() {
        @Override public void run() { masquerEcran(false); }
    };

    private View construireEcran() {
        FrameLayout racine = new FrameLayout(this);
        racine.setBackgroundColor(Color.BLACK);

        TextClock horloge = new TextClock(this);
        horloge.setFormat24Hour("HH:mm");
        horloge.setFormat12Hour("HH:mm");
        horloge.setTextColor(Color.parseColor("#8E8E93"));
        horloge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        horloge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        FrameLayout.LayoutParams lpH = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lpH.topMargin = dp(18);
        racine.addView(horloge, lpH);

        LinearLayout centre = new LinearLayout(this);
        centre.setOrientation(LinearLayout.VERTICAL);
        centre.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout zone = new FrameLayout(this);
        int taille = dp(110);
        anneau = new View(this);
        GradientDrawable cercle = new GradientDrawable();
        cercle.setShape(GradientDrawable.OVAL);
        cercle.setColor(Color.TRANSPARENT);
        cercle.setStroke(dp(2), Color.WHITE);
        anneau.setBackground(cercle);
        zone.addView(anneau, new FrameLayout.LayoutParams(taille, taille, Gravity.CENTER));
        View point = new View(this);
        GradientDrawable rond = new GradientDrawable();
        rond.setShape(GradientDrawable.OVAL);
        rond.setColor(Color.WHITE);
        point.setBackground(rond);
        zone.addView(point, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
        centre.addView(zone, new LinearLayout.LayoutParams(taille, taille));

        titre = new TextView(this);
        titre.setTextColor(Color.WHITE);
        titre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        titre.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams lpT = new LinearLayout.LayoutParams(-2, -2);
        lpT.topMargin = dp(28);
        centre.addView(titre, lpT);

        sousTitre = new TextView(this);
        sousTitre.setTextColor(Color.parseColor("#8E8E93"));
        sousTitre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(-2, -2);
        lpS.topMargin = dp(8);
        centre.addView(sousTitre, lpS);

        TextView astuce = new TextView(this);
        astuce.setText("Touche l'écran pour voir l'appli CarPlay");
        astuce.setTextColor(Color.parseColor("#48484A"));
        astuce.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        FrameLayout.LayoutParams lpA = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lpA.bottomMargin = dp(18);
        racine.addView(astuce, lpA);

        racine.addView(centre, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // Toucher = laisser voir l'appli CarPlay en dessous
        racine.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { masquerEcran(false); }
        });
        // Appui long = menu caché (réglages, toutes les applis…)
        racine.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                masquerEcran(true);
                startActivity(new Intent(OverlayService.this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.EXTRA_MENU, true));
                return true;
            }
        });
        return racine;
    }

    private void demarrerPulsation() {
        if (anneau == null) return;
        if (pulsation != null) pulsation.cancel();
        ObjectAnimator sx = ObjectAnimator.ofFloat(anneau, "scaleX", 0.55f, 1.25f);
        ObjectAnimator sy = ObjectAnimator.ofFloat(anneau, "scaleY", 0.55f, 1.25f);
        ObjectAnimator a = ObjectAnimator.ofFloat(anneau, "alpha", 0.9f, 0f);
        for (ObjectAnimator o : new ObjectAnimator[]{sx, sy, a}) {
            o.setRepeatCount(ValueAnimator.INFINITE);
            o.setRepeatMode(ValueAnimator.RESTART);
        }
        pulsation = new AnimatorSet();
        pulsation.playTogether(sx, sy, a);
        pulsation.setDuration(1800);
        pulsation.setInterpolator(new AccelerateDecelerateInterpolator());
        pulsation.start();
    }

    // ---------------------------------------------------------------- barre de volume façon iOS

    private void montrerVolume() {
        if (!peutAfficher(this) || audio == null) return;
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        float p = vol / (float) max;

        if (barreVolume == null) {
            largeurBarre = dp(260);
            FrameLayout pilule = new FrameLayout(this);
            GradientDrawable fond = new GradientDrawable();
            fond.setColor(Color.parseColor("#E61C1C1E"));
            fond.setCornerRadius(dp(26));
            pilule.setBackground(fond);
            pilule.setPadding(dp(16), 0, dp(20), 0);

            LinearLayout ligne = new LinearLayout(this);
            ligne.setOrientation(LinearLayout.HORIZONTAL);
            ligne.setGravity(Gravity.CENTER_VERTICAL);

            iconeVolume = new TextView(this);
            iconeVolume.setTextColor(Color.WHITE);
            iconeVolume.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            ligne.addView(iconeVolume, new LinearLayout.LayoutParams(dp(30), -2));

            FrameLayout piste = new FrameLayout(this);
            GradientDrawable gp = new GradientDrawable();
            gp.setColor(Color.parseColor("#48484A"));
            gp.setCornerRadius(dp(4));
            piste.setBackground(gp);
            remplissage = new View(this);
            GradientDrawable gr = new GradientDrawable();
            gr.setColor(Color.WHITE);
            gr.setCornerRadius(dp(4));
            remplissage.setBackground(gr);
            piste.addView(remplissage, new FrameLayout.LayoutParams(0, -1));
            LinearLayout.LayoutParams lpP = new LinearLayout.LayoutParams(largeurBarre - dp(66), dp(8));
            lpP.leftMargin = dp(6);
            ligne.addView(piste, lpP);

            pilule.addView(ligne, new FrameLayout.LayoutParams(-1, -1));
            barreVolume = pilule;

            WindowManager.LayoutParams lp = params(largeurBarre, dp(52), false);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(16);
            barreVolume.setAlpha(0f);
            try { wm.addView(barreVolume, lp); } catch (Exception e) { barreVolume = null; return; }
        }
        iconeVolume.setText(vol == 0 ? "🔇" : (p < 0.5f ? "🔉" : "🔊"));
        FrameLayout.LayoutParams lpR = (FrameLayout.LayoutParams) remplissage.getLayoutParams();
        lpR.width = Math.round((largeurBarre - dp(66)) * p);
        remplissage.setLayoutParams(lpR);
        barreVolume.animate().cancel();
        barreVolume.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start();
        handler.removeCallbacks(cacherVolume);
        handler.postDelayed(cacherVolume, 1800);
    }

    private final Runnable cacherVolume = new Runnable() {
        @Override public void run() {
            final View v = barreVolume;
            if (v == null) return;
            barreVolume = null;
            v.animate().alpha(0f).setDuration(300).withEndAction(new Runnable() {
                @Override public void run() { try { wm.removeView(v); } catch (Exception ignored) { } }
            }).start();
        }
    };

    // ---------------------------------------------------------------- événements

    private static boolean estTelephone(BluetoothDevice d) {
        try {
            String nom = d.getName();
            if (nom != null && nom.toLowerCase().contains("iphone")) return true;
            BluetoothClass c = d.getBluetoothClass();
            return c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE;
        } catch (SecurityException e) { return false; }
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String a = intent.getAction();
            if (a == null) return;
            if ("android.media.VOLUME_CHANGED_ACTION".equals(a)) {
                int type = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1);
                if (type == AudioManager.STREAM_MUSIC && prefs.getBoolean(MainActivity.KEY_BARRE_VOL, true)) montrerVolume();
                return;
            }
            BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (d == null || !estTelephone(d)) return;
            if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(a)) {
                iphoneConnecte = true;
                majTextes();
                if (ecran != null) programmerDisparition();
            } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(a)) {
                // L'iPhone est parti : CarLetter retombe sur sa page de connexion, on la recouvre
                iphoneConnecte = false;
                afficherEcran();
            }
        }
    };
}
