package com.helkiis.carplay;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Liste des applis : pour choisir l'appli CarPlay, ou pour lancer n'importe quelle appli. */
public class AppListActivity extends Activity {

    static final String EXTRA_MODE = "mode";
    static final int MODE_CHOISIR = 0;
    static final int MODE_LANCER = 1;

    private static final String[] INDICES_CARPLAY = {
            "carplay", "zlink", "autokit", "carbit", "tlink", "carlink", "boxtoapp",
            "smartlink", "easyconnect", "phonelink", "phone link", "auto link", "autolink"
    };

    private static class App {
        String nom;
        String pkg;
        Drawable icone;
        boolean suggere;
    }

    private final List<App> apps = new ArrayList<>();
    private int mode;

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mode = getIntent().getIntExtra(EXTRA_MODE, MODE_LANCER);
        chargerApps();

        LinearLayout racine = new LinearLayout(this);
        racine.setOrientation(LinearLayout.VERTICAL);
        racine.setBackgroundColor(Color.BLACK);

        TextView entete = new TextView(this);
        entete.setText(mode == MODE_CHOISIR ? "Quelle appli est ton CarPlay ?" : "Toutes les applis");
        entete.setTextColor(Color.WHITE);
        entete.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        entete.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        entete.setPadding(dp(24), dp(20), dp(24), dp(12));
        racine.addView(entete);

        ListView liste = new ListView(this);
        liste.setDivider(null);
        liste.setAdapter(new Adaptateur());
        liste.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                choisir(apps.get(position));
            }
        });
        racine.addView(liste, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(racine);
    }

    private void chargerApps() {
        PackageManager pm = getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> trouves = pm.queryIntentActivities(i, 0);
        for (ResolveInfo r : trouves) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            App a = new App();
            a.pkg = pkg;
            a.nom = String.valueOf(r.loadLabel(pm));
            try { a.icone = r.loadIcon(pm); } catch (Exception ignored) { }
            String cherche = (a.nom + " " + pkg).toLowerCase();
            for (String indice : INDICES_CARPLAY) {
                if (cherche.contains(indice)) { a.suggere = true; break; }
            }
            boolean doublon = false;
            for (App b : apps) if (b.pkg.equals(pkg)) { doublon = true; break; }
            if (!doublon) apps.add(a);
        }
        Collections.sort(apps, new Comparator<App>() {
            @Override
            public int compare(App x, App y) {
                if (mode == MODE_CHOISIR && x.suggere != y.suggere) return x.suggere ? -1 : 1;
                return x.nom.compareToIgnoreCase(y.nom);
            }
        });
    }

    private void choisir(App a) {
        if (mode == MODE_CHOISIR) {
            getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).edit()
                    .putString(MainActivity.KEY_PKG, a.pkg).apply();
            Toast.makeText(this, "C'est noté : CarPlay = " + a.nom, Toast.LENGTH_LONG).show();
            finish();
        } else {
            Intent i = getPackageManager().getLaunchIntentForPackage(a.pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
            finish();
        }
    }

    private class Adaptateur extends BaseAdapter {
        @Override public int getCount() { return apps.size(); }
        @Override public Object getItem(int p) { return apps.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int p, View convertView, ViewGroup parent) {
            LinearLayout ligne = new LinearLayout(AppListActivity.this);
            ligne.setOrientation(LinearLayout.HORIZONTAL);
            ligne.setGravity(Gravity.CENTER_VERTICAL);
            ligne.setPadding(dp(24), dp(10), dp(24), dp(10));

            App a = apps.get(p);
            ImageView img = new ImageView(AppListActivity.this);
            if (a.icone != null) img.setImageDrawable(a.icone);
            ligne.addView(img, new LinearLayout.LayoutParams(dp(44), dp(44)));

            TextView nom = new TextView(AppListActivity.this);
            nom.setText(a.nom);
            nom.setTextColor(Color.WHITE);
            nom.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = dp(16);
            ligne.addView(nom, lp);

            if (mode == MODE_CHOISIR && a.suggere) {
                TextView tag = new TextView(AppListActivity.this);
                tag.setText("probablement celle-là");
                tag.setTextColor(Color.parseColor("#0A84FF"));
                tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                ligne.addView(tag);
            }
            return ligne;
        }
    }
}
