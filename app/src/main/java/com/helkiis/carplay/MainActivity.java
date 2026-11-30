package com.helkiis.carplay;

import android.Manifest;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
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
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.Set;

/**
 * Écran d'accueil façon CarPlay :
 * écran noir "En attente de l'iPhone", puis ouverture automatique
 * de l'appli CarPlay dès qu'un iPhone est branché (USB) ou connecté (Bluetooth).
 */
public class MainActivity extends Activity {

    static final String PREFS = "reglages";
    static final String KEY_PKG = "carplay_pkg";
    static final String KEY_DIRECT = "ouvrir_direct";
    static final String KEY_DELAI = "delai_s";
    static final String KEY_BARRE_VOL = "barre_volume";
    static final String KEY_PERM_DEMANDEE = "perm_overlay_demandee";
    static final String EXTRA_MENU = "menu";
    static final int[] DELAIS = {0, 3, 6, 10, 15};

    private static final int APPLE_VENDOR_ID = 0x05AC;
    private static final long POLL_MS = 1500;

    /** Vrai une fois le premier affichage après le démarrage de la voiture passé. */
    private static boolean premierAffichageFait = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private TextView titre;
    private TextView sousTitre;
    private View anneau;
    private AnimatorSet pulsation;

    private boolean enPremierPlan = false;
    private boolean pret = true;          // peut lancer CarPlay automatiquement
    private boolean dejaConnecte = false;
    private boolean btIphone = false;     // info venue du Bluetooth
    private boolean receiversActifs = false;
    private boolean lancementPrevu = false;
    private boolean pasDAuto = false;     // on vient du menu caché : ne rien ouvrir tout seul

    // ---------------------------------------------------------------- interface

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(construireEcran());
        demanderPermissionBluetooth();
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_MENU, false)) pasDAuto = true;
        if (OverlayService.peutAfficher(this)) demarrerService(null, false);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra(EXTRA_MENU, false)) {
            pasDAuto = true;
            handler.post(new Runnable() { @Override public void run() { afficherMenu(); } });
        }
    }

    private void demarrerService(String action, boolean iphone) {
        Intent i = new Intent(this, OverlayService.class);
        if (action != null) i.setAction(action);
        i.putExtra("iphone", iphone);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Exception ignored) { }
    }

    private void demanderPermissionOverlay() {
        if (Build.VERSION.SDK_INT < 23) return;
        Toast.makeText(this, "Active « Afficher par-dessus les autres applis » pour Accueil CarPlay", Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            ouvrirReglage(Settings.ACTION_SETTINGS);
        }
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private View construireEcran() {
        FrameLayout racine = new FrameLayout(this);
        racine.setBackgroundColor(Color.BLACK);

        // Heure en haut, discrète
        TextClock horloge = new TextClock(this);
        horloge.setFormat24Hour("HH:mm");
        horloge.setFormat12Hour("HH:mm");
        horloge.setTextColor(Color.parseColor("#8E8E93"));
        horloge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        horloge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        FrameLayout.LayoutParams lpHorloge = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lpHorloge.topMargin = dp(18);
        racine.addView(horloge, lpHorloge);

        // Bloc central
        LinearLayout centre = new LinearLayout(this);
        centre.setOrientation(LinearLayout.VERTICAL);
        centre.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout zoneAnneau = new FrameLayout(this);
        int taille = dp(110);

        anneau = new View(this);
        GradientDrawable cercle = new GradientDrawable();
        cercle.setShape(GradientDrawable.OVAL);
        cercle.setColor(Color.TRANSPARENT);
        cercle.setStroke(dp(2), Color.WHITE);
        anneau.setBackground(cercle);
        zoneAnneau.addView(anneau, new FrameLayout.LayoutParams(taille, taille, Gravity.CENTER));

        View point = new View(this);
        GradientDrawable rond = new GradientDrawable();
        rond.setShape(GradientDrawable.OVAL);
        rond.setColor(Color.WHITE);
        point.setBackground(rond);
        zoneAnneau.addView(point, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));

        centre.addView(zoneAnneau, new LinearLayout.LayoutParams(taille, taille));

        titre = new TextView(this);
        titre.setTextColor(Color.WHITE);
        titre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        titre.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titre.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpTitre = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpTitre.topMargin = dp(28);
        centre.addView(titre, lpTitre);

        sousTitre = new TextView(this);
        sousTitre.setTextColor(Color.parseColor("#8E8E93"));
        sousTitre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sousTitre.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        sousTitre.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpSous = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpSous.topMargin = dp(8);
        centre.addView(sousTitre, lpSous);

        racine.addView(centre, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        afficherAttente();

        // Toucher = ouvrir CarPlay ; appui long = menu caché
        racine.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ouvrirCarPlay(); }
        });
        racine.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { afficherMenu(); return true; }
        });
        return racine;
    }

    private void afficherAttente() {
        titre.setText("En attente de l'iPhone");
        sousTitre.setText("Branche ton iPhone ou active le Bluetooth");
    }

    private void afficherConnecte() {
        titre.setText("iPhone connecté");
        sousTitre.setText("Touche l'écran pour ouvrir CarPlay");
    }

    private void demarrerPulsation() {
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

    private void pleinEcran() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) pleinEcran();
    }

    // ---------------------------------------------------------------- cycle de vie

    @Override
    protected void onResume() {
        super.onResume();
        enPremierPlan = true;
        pleinEcran();
        demarrerPulsation();
        activerReceivers();

        if (prefs.getString(KEY_PKG, null) == null) {
            // Premier lancement : on choisit l'appli CarPlay
            Toast.makeText(this, "Choisis ton appli CarPlay (ZLink, AutoKit…)", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, AppListActivity.class)
                    .putExtra(AppListActivity.EXTRA_MODE, AppListActivity.MODE_CHOISIR));
            return;
        }

        if (pasDAuto) { pasDAuto = false; return; }

        // Nouveau mode : notre écran par-dessus CarLetter, qui se connecte en dessous
        if (OverlayService.peutAfficher(this)) {
            boolean connecte = iphoneUsb() || iphoneBluetooth();
            if (!premierAffichageFait || !connecte) {
                premierAffichageFait = true;
                demarrerService(OverlayService.ACTION_AFFICHER, connecte);
                handler.postDelayed(new Runnable() {
                    @Override public void run() { if (enPremierPlan) ouvrirCarPlay(); }
                }, 250);
                return;
            }
        } else if (!prefs.getBoolean(KEY_PERM_DEMANDEE, false)) {
            prefs.edit().putBoolean(KEY_PERM_DEMANDEE, true).apply();
            demanderPermissionOverlay();
            return;
        }

        if (!premierAffichageFait) {
            premierAffichageFait = true;
            if (prefs.getBoolean(KEY_DIRECT, false)) {
                pret = false;
                handler.postDelayed(new Runnable() {
                    @Override public void run() { if (enPremierPlan) ouvrirCarPlay(); }
                }, 1200);
            }
        }
        handler.removeCallbacks(verification);
        handler.post(verification);
    }

    @Override
    protected void onPause() {
        super.onPause();
        enPremierPlan = false;
        handler.removeCallbacks(verification);
        handler.removeCallbacks(lancementDiffere);
        lancementPrevu = false;
        if (pulsation != null) pulsation.cancel();
    }

    @Override
    protected void onDestroy() {
        desactiverReceivers();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // Écran d'accueil : le bouton retour ne fait rien.
    }

    // ---------------------------------------------------------------- détection iPhone

    private final Runnable verification = new Runnable() {
        @Override
        public void run() {
            if (!enPremierPlan) return;
            majEtat(iphoneUsb() || iphoneBluetooth());
            handler.postDelayed(this, POLL_MS);
        }
    };

    private void majEtat(boolean connecte) {
        if (connecte) {
            if (pret) {
                pret = false;
                dejaConnecte = true;
                // On reste sur l'écran noir le temps que CarPlay se connecte vraiment :
                // souvent l'appli CarPlay s'ouvre d'elle-même une fois prête.
                int delai = prefs.getInt(KEY_DELAI, 6);
                titre.setText("Connexion à l'iPhone…");
                sousTitre.setText("CarPlay arrive");
                lancementPrevu = true;
                handler.postDelayed(lancementDiffere, delai * 1000L);
                return;
            }
            if (lancementPrevu) return;
            if (!dejaConnecte) dejaConnecte = true;
            afficherConnecte();
        } else {
            // L'iPhone est parti : on se réarme pour la prochaine connexion
            handler.removeCallbacks(lancementDiffere);
            lancementPrevu = false;
            pret = true;
            dejaConnecte = false;
            afficherAttente();
        }
    }

    private final Runnable lancementDiffere = new Runnable() {
        @Override
        public void run() {
            lancementPrevu = false;
            if (enPremierPlan) ouvrirCarPlay();
        }
    };

    private boolean iphoneUsb() {
        try {
            UsbManager usb = (UsbManager) getSystemService(Context.USB_SERVICE);
            if (usb == null) return false;
            for (UsbDevice d : usb.getDeviceList().values()) {
                if (d.getVendorId() == APPLE_VENDOR_ID) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private boolean estIphone(BluetoothDevice d) {
        try {
            String nom = d.getName();
            if (nom != null && nom.toLowerCase().contains("iphone")) return true;
            BluetoothClass c = d.getBluetoothClass();
            if (c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE) return true;
        } catch (SecurityException ignored) { }
        return false;
    }

    private boolean iphoneBluetooth() {
        if (btIphone) return true;
        try {
            BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
            if (bt == null || !bt.isEnabled()) return false;
            Set<BluetoothDevice> appaires = bt.getBondedDevices();
            if (appaires == null) return false;
            Method estConnecte = BluetoothDevice.class.getMethod("isConnected");
            for (BluetoothDevice d : appaires) {
                if (estIphone(d) && (Boolean) estConnecte.invoke(d)) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) return;
            if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d != null && estIphone(d)) btIphone = true;
            } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d != null && estIphone(d)) btIphone = false;
            }
            if (enPremierPlan) {
                handler.removeCallbacks(verification);
                handler.post(verification);
            }
        }
    };

    private void activerReceivers() {
        if (receiversActifs) return;
        IntentFilter f = new IntentFilter();
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(receiver, f);
            }
            receiversActifs = true;
        } catch (Exception ignored) { }
    }

    private void desactiverReceivers() {
        if (!receiversActifs) return;
        try { unregisterReceiver(receiver); } catch (Exception ignored) { }
        receiversActifs = false;
    }

    private void demanderPermissionBluetooth() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
        }
    }

    // ---------------------------------------------------------------- actions

    private void ouvrirCarPlay() {
        String pkg = prefs.getString(KEY_PKG, null);
        if (pkg == null) {
            startActivity(new Intent(this, AppListActivity.class)
                    .putExtra(AppListActivity.EXTRA_MODE, AppListActivity.MODE_CHOISIR));
            return;
        }
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) {
            Toast.makeText(this, "Appli CarPlay introuvable, choisis-la à nouveau", Toast.LENGTH_LONG).show();
            prefs.edit().remove(KEY_PKG).apply();
            startActivity(new Intent(this, AppListActivity.class)
                    .putExtra(AppListActivity.EXTRA_MODE, AppListActivity.MODE_CHOISIR));
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        } catch (Exception e) {
            Toast.makeText(this, "Impossible d'ouvrir l'appli CarPlay", Toast.LENGTH_LONG).show();
        }
    }

    private void afficherMenu() {
        final boolean direct = prefs.getBoolean(KEY_DIRECT, false);
        String[] choix = {
                "Ouvrir CarPlay",
                "Toutes les applis",
                "Choisir l'appli CarPlay",
                direct ? "Démarrage : ouvrir CarPlay direct (changer)"
                       : "Démarrage : attendre l'iPhone (changer)",
                "Réglages Android",
                "Changer d'écran d'accueil",
                "Attente avant CarPlay : " + prefs.getInt(KEY_DELAI, 6) + " s (changer)",
                "Barre de volume iOS : " + (prefs.getBoolean(KEY_BARRE_VOL, true) ? "oui" : "non") + " (changer)",
                OverlayService.peutAfficher(this) ? "Écran par-dessus CarLetter : autorisé ✓" : "Autoriser l'écran par-dessus CarLetter"
        };
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Menu")
                .setItems(choix, (dialog, which) -> {
                    switch (which) {
                        case 0: ouvrirCarPlay(); break;
                        case 1:
                            startActivity(new Intent(this, AppListActivity.class)
                                    .putExtra(AppListActivity.EXTRA_MODE, AppListActivity.MODE_LANCER));
                            break;
                        case 2:
                            startActivity(new Intent(this, AppListActivity.class)
                                    .putExtra(AppListActivity.EXTRA_MODE, AppListActivity.MODE_CHOISIR));
                            break;
                        case 3:
                            prefs.edit().putBoolean(KEY_DIRECT, !direct).apply();
                            Toast.makeText(this, !direct
                                    ? "Au démarrage : CarPlay s'ouvre direct"
                                    : "Au démarrage : on attend l'iPhone", Toast.LENGTH_LONG).show();
                            break;
                        case 4: ouvrirReglage(Settings.ACTION_SETTINGS); break;
                        case 5: ouvrirReglage(Settings.ACTION_HOME_SETTINGS); break;
                        case 6: {
                            int actuel = prefs.getInt(KEY_DELAI, 6), suivant = DELAIS[0];
                            for (int i = 0; i < DELAIS.length; i++) {
                                if (DELAIS[i] == actuel) { suivant = DELAIS[(i + 1) % DELAIS.length]; break; }
                            }
                            prefs.edit().putInt(KEY_DELAI, suivant).apply();
                            Toast.makeText(this, "Attente avant CarPlay : " + suivant + " s", Toast.LENGTH_LONG).show();
                            break;
                        }
                        case 7: {
                            boolean b = !prefs.getBoolean(KEY_BARRE_VOL, true);
                            prefs.edit().putBoolean(KEY_BARRE_VOL, b).apply();
                            Toast.makeText(this, b ? "Barre de volume iOS activée" : "Barre de volume iOS désactivée", Toast.LENGTH_LONG).show();
                            break;
                        }
                        case 8:
                            if (OverlayService.peutAfficher(this)) demarrerService(null, false);
                            else demanderPermissionOverlay();
                            break;
                    }
                })
                .show();
    }

    private void ouvrirReglage(String action) {
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) { }
        }
    }
}
