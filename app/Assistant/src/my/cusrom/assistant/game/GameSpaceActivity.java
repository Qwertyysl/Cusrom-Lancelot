package my.cusrom.assistant.game;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import my.cusrom.assistant.R;
import my.cusrom.assistant.sound.SoundEngine;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.ui.Ui;

/**
 * Settings › Game Space (reka bentuk 4B): grid game (tekan = main, tekan lama = buang,
 * "+ Tambah" = pemilih), masa main 7 hari (UsageStatsManager), 4 jubin togol semasa bermain,
 * amaran akses Jangan Ganggu hanya bila belum diberi.
 */
public class GameSpaceActivity extends Activity {
    private static final long WEEK = 7L * 24 * 60 * 60 * 1000;
    private LinearLayout dndGroup;
    private GridLayout grid;
    private TextView weekText;
    private LinearLayout statsBox, sessList;
    private List<Object[]> games = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final int[] SND_SUB = {R.string.game_snd_normal_sub, R.string.game_snd_steps_sub,
            R.string.game_snd_immersive_sub, R.string.game_snd_off_sub};

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.game_space), getString(R.string.game_sub));
        LinearLayout g0 = Ui.group(root);
        ((LinearLayout.LayoutParams) g0.getLayoutParams()).topMargin = Ui.dp(this, 12);
        Ui.toggle(g0, R.drawable.ic_m_game, getString(R.string.game_space), getString(R.string.game_auto_sub),
                Features.on(this, "game_enabled", true), on -> { Features.put(this, "game_enabled", on); Features.sync(this); });

        // Kad game + masa main
        Ui.Pal p = Ui.pal(this);
        LinearLayout hero = Ui.hero(root, Ui.TONE_SECONDARY);
        hero.addView(Ui.text(this, getString(R.string.game_your_games), 20, p.onSecondaryC, false));
        weekText = Ui.text(this, getString(R.string.picker_loading), 14, Ui.alpha(p.onSecondaryC, 0.8f), false);
        weekText.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 12));
        hero.addView(weekText);
        grid = new GridLayout(this);
        grid.setColumnCount(4);
        hero.addView(grid, new LinearLayout.LayoutParams(-1, -2));

        // Sesi direkod (GameStats): ringkasan 7 hari + senarai sesi terkini
        Ui.section(root, getString(R.string.gs_recent));
        statsBox = Ui.hero(root, Ui.TONE_PRIMARY);
        ((LinearLayout.LayoutParams) statsBox.getLayoutParams()).topMargin = 0;
        sessList = Ui.group(root);
        ((LinearLayout.LayoutParams) sessList.getLayoutParams()).topMargin = Ui.dp(this, 8);
        LinearLayout sumG = Ui.group(root);
        ((LinearLayout.LayoutParams) sumG.getLayoutParams()).topMargin = Ui.dp(this, 8);
        Ui.toggle(sumG, R.drawable.ic_m_timer, getString(R.string.gs_summary), getString(R.string.gs_summary_sub),
                Features.on(this, "game_summary", true),
                on -> Features.prefs(this).edit().putBoolean("game_summary", on).apply());

        // Semasa bermain: 4 jubin togol
        Ui.section(root, getString(R.string.game_sec_playing));
        Ui.Grid tiles = Ui.grid(root);
        tile(tiles, R.drawable.ic_m_dnd, R.string.game_dnd, "game_dnd", true, Ui.TONE_PRIMARY);
        tile(tiles, R.drawable.ic_m_call_off, R.string.game_block_calls, "game_block_calls", false, Ui.TONE_TERTIARY);
        tile(tiles, R.drawable.ic_m_game, R.string.game_panel, "game_panel", true, Ui.TONE_SECONDARY);
        tile(tiles, R.drawable.ic_m_sun, R.string.game_bright, "game_bright", false, Ui.TONE_SURFACE);
        tile(tiles, R.drawable.ic_m_bolt, R.string.game_boost, "game_boost", false, Ui.TONE_TERTIARY);

        // Resolusi render per game (Game Mode Android): kurang piksel = GPU kurang beban
        Ui.section(root, getString(R.string.game_sec_res));
        LinearLayout res = Ui.group(root);
        Ui.nav(res, R.drawable.ic_m_game, getString(R.string.game_res_title),
                getString(R.string.game_res_sub), this::pickScaleGame);

        // Pemacu Vulkan pilihan (PanVK) per game; lalai kekal pemacu ROM
        if (GpuDriver.available(this)) {
            Ui.section(root, getString(R.string.game_sec_gpu));
            LinearLayout gpu = Ui.group(root);
            Ui.nav(gpu, R.drawable.ic_m_speed, getString(R.string.game_gpu_title),
                    getString(R.string.game_gpu_sub, GpuDriver.version(this)), this::pickGpuGame);
        }
        // Bunyi semasa bermain (SoundEngine): tapak kaki / imersif / tanpa kesan
        Ui.section(root, getString(R.string.game_sec_sound));
        LinearLayout snd = Ui.group(root);
        String[] modes = {getString(R.string.game_snd_normal), getString(R.string.game_snd_steps),
                getString(R.string.game_snd_immersive), getString(R.string.game_snd_off)};
        TextView sndSub = Ui.text(this, "", 13, p.onSurfaceVar, false);
        int cur = Features.prefs(this).getInt("game_audio", SoundEngine.GAME_AUDIO_NORMAL);
        Ui.chips(snd, getString(R.string.game_snd_title), modes, cur, i -> {
            Features.prefs(this).edit().putInt("game_audio", i).apply();
            sndSub.setText(SND_SUB[i]);
            SoundEngine.get(this).apply();
        });
        sndSub.setText(SND_SUB[Math.max(0, Math.min(cur, 3))]);
        sndSub.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 16), Ui.dp(this, 14));
        snd.addView(sndSub);

        // Bypass charging: khas semasa bermain (ChargeGuard memegang cas hanya bila game di depan)
        Ui.section(root, getString(R.string.bypass_title));
        LinearLayout bp = Ui.group(root);
        boolean ccOk = my.cusrom.assistant.charge.LineageHealth.supported();
        android.widget.Switch bsw = Ui.toggle(bp, R.drawable.ic_m_plug, getString(R.string.bypass_title),
                getString(ccOk ? R.string.bypass_sub : R.string.charging_unavailable),
                my.cusrom.assistant.charge.ChargeGuard.prefs(this).getBoolean(my.cusrom.assistant.charge.ChargeGuard.KEY_BYPASS, false),
                on -> {
                    my.cusrom.assistant.charge.ChargeGuard.prefs(this).edit()
                            .putBoolean(my.cusrom.assistant.charge.ChargeGuard.KEY_BYPASS, on).apply();
                    my.cusrom.assistant.charge.ChargeGuard.get(this).refresh();
                });
        if (!ccOk) { bsw.setEnabled(false); ((View) bsw.getParent()).setAlpha(0.5f); ((View) bsw.getParent()).setClickable(false); }

        dndGroup = Ui.group(root);
        ((LinearLayout.LayoutParams) dndGroup.getLayoutParams()).topMargin = Ui.dp(this, 12);
        Ui.nav(dndGroup, R.drawable.ic_m_shield, getString(R.string.game_dnd_access),
                getString(R.string.game_dnd_needed),
                () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));
        Ui.note(root, getString(R.string.game_note2));
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean ok = getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();
        dndGroup.setVisibility(ok ? View.GONE : View.VISIBLE);
        if (ok) {
            try { GameSpace.ruleId(this, getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
        }
        Features.sync(this);
        loadGames();
        loadSessions();
    }

    /** Ringkasan 7 hari & 10 sesi terkini (fail JSON GameStats), dimuat di latar. */
    private void loadSessions() {
        new Thread(() -> {
            List<GameStats.Session> all = GameStats.load(this);
            PackageManager pm = getPackageManager();
            Map<String, Drawable> icons = new java.util.HashMap<>();
            for (int i = 0; i < all.size() && i < 10; i++) {
                String pkg = all.get(i).pkg;
                if (icons.containsKey(pkg)) continue;
                try { icons.put(pkg, pm.getApplicationIcon(pkg)); } catch (Exception e) { icons.put(pkg, null); }
            }
            main.post(() -> renderSessions(all, icons));
        }, "game-sessions").start();
    }

    private void renderSessions(List<GameStats.Session> all, Map<String, Drawable> icons) {
        if (isFinishing() || isDestroyed()) return;
        Ui.Pal p = Ui.pal(this);
        int fg = p.onPrimaryC;
        statsBox.removeAllViews();
        sessList.removeAllViews();
        long since = System.currentTimeMillis() - WEEK, play = 0, fsum = 0;
        long[] modes = new long[4];
        int n = 0, fn = 0;
        for (GameStats.Session s : all) {
            if (s.start < since) continue;
            n++; play += s.playMs; fsum += s.fpsSum; fn += s.fpsN;
            for (int i = 0; i < 4; i++) modes[i] += s.modeMs[i];
        }
        statsBox.addView(Ui.text(this, getString(R.string.gs_week), 14, Ui.alpha(fg, 0.8f), false));
        sessList.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        for (int i = 0; i < all.size() && i < 10; i++) {
            GameStats.Session s = all.get(i);
            View v = GameSessionActivity.sessionRow(this, s, icons.get(s.pkg));
            v.setClickable(true);   // sebelum addView: restyle() memberi riak hanya pada baris boleh ketik
            v.setOnClickListener(x -> startActivity(new Intent(this, GameSessionActivity.class)
                    .putExtra(GameSessionActivity.EXTRA_START, s.start)));
            sessList.addView(v);
        }
        if (n == 0) {
            TextView t = Ui.text(this, getString(R.string.gs_empty), 15, fg, false);
            t.setPadding(0, Ui.dp(this, 8), 0, 0);
            statsBox.addView(t);
            return;
        }
        LinearLayout r = Ui.hrow(statsBox);
        Ui.stat(r, getString(R.string.gs_play), GameStats.dur(this, play), fg).setTextSize(24);
        Ui.stat(r, getString(R.string.gs_avg), fn > 0 ? String.valueOf(Math.round((float) fsum / fn)) : "--", fg).setTextSize(24);
        Ui.stat(r, getString(R.string.gs_sessions), String.valueOf(n), fg).setTextSize(24);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 8));
        bl.topMargin = Ui.dp(this, 14);
        statsBox.addView(GameSessionActivity.modeBar(this, modes, 8), bl);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
        ll.topMargin = Ui.dp(this, 8);
        statsBox.addView(GameSessionActivity.legend(this, modes, Ui.alpha(fg, 0.85f)), ll);

    }

    private void tile(Ui.Grid g, int icon, int label, String key, boolean def, int tone) {
        final TextView[] sub = new TextView[1];
        sub[0] = Ui.tile(g, icon, getString(label), state(Features.on(this, key, def)), tone, () -> {
            boolean on = !Features.on(this, key, def);
            Features.put(this, key, on);
            if (key.equals("game_block_calls")) {
                try { GameSpace.ruleId(this, getSystemService(NotificationManager.class)); } catch (Exception ignored) { }
            }
            Features.sync(this);
            sub[0].setText(state(on));
        });
    }

    private String state(boolean on) { return getString(on ? R.string.state_on : R.string.state_off); }

    /** Senarai game + masa main 7 hari, dimuat di latar. */
    private void loadGames() {
        Context c = this;
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Map<String, UsageStats> us = Collections.emptyMap();
            try {
                long now = System.currentTimeMillis();
                us = getSystemService(UsageStatsManager.class).queryAndAggregateUsageStats(now - WEEK, now);
            } catch (Exception ignored) { }
            List<Object[]> rows = new ArrayList<>();
            List<String> seen = new ArrayList<>();
            long total = 0;
            for (ResolveInfo r : pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                String pkg = r.activityInfo.packageName;
                if (seen.contains(pkg) || !GameSpace.isGame(c, pkg)) continue;
                seen.add(pkg);
                UsageStats s = us.get(pkg);
                long t = s == null ? 0 : s.getTotalTimeInForeground();
                total += t;
                rows.add(new Object[]{String.valueOf(r.loadLabel(pm)), pkg, r.loadIcon(pm), t});
            }
            rows.sort((a, b) -> Long.compare((Long) b[3], (Long) a[3]));
            final long tot = total;
            main.post(() -> render(rows, tot));
        }, "games").start();
    }

    private void render(List<Object[]> rows, long total) {
        if (isFinishing() || isDestroyed()) return;
        games = rows;
        Ui.Pal p = Ui.pal(this);
        weekText.setText(rows.isEmpty() ? getString(R.string.game_none)
                : getString(R.string.game_week, dur(total)));
        grid.removeAllViews();
        for (Object[] r : rows) {
            String pkg = (String) r[1];
            String name = (String) r[0];
            View v = cell((Drawable) r[2], name, (Long) r[3] > 0 ? dur((Long) r[3]) : null, p, false);
            v.setOnClickListener(x -> {
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) startActivity(i);
            });
            v.setOnLongClickListener(x -> {
                new AlertDialog.Builder(this)
                        .setMessage(getString(R.string.game_remove_q, name))
                        .setPositiveButton(R.string.game_remove, (d, w) -> {
                            Set<String> gs = Features.set(this, "games"), n = Features.set(this, "not_games");
                            gs.remove(pkg); n.add(pkg);
                            Features.putSet(this, "games", gs);
                            Features.putSet(this, "not_games", n);
                            loadGames();
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return true;
            });
            grid.addView(v, cellLp());
        }
        View add = cell(null, getString(R.string.game_add), null, p, true);
        add.setOnClickListener(x -> startActivity(new Intent(this, GamePickerActivity.class)));
        grid.addView(add, cellLp());
    }

    /** Pilih game, kemudian resolusi. */
    private void pickScaleGame() {
        if (games.isEmpty()) {
            new AlertDialog.Builder(this).setMessage(R.string.game_none)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        String[] names = new String[games.size()];
        for (int i = 0; i < names.length; i++) {
            String pkg = (String) games.get(i)[1];
            names[i] = games.get(i)[0] + "  ·  " + GameScale.percent(GameScale.get(this, pkg));
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.game_res_title)
                .setItems(names, (d, w) -> pickScale((String) games.get(w)[0], (String) games.get(w)[1]))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pickGpuGame() {
        if (games.isEmpty()) {
            new AlertDialog.Builder(this).setMessage(R.string.game_none)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        String[] names = new String[games.size()];
        for (int i = 0; i < names.length; i++) {
            String pkg = (String) games.get(i)[1];
            names[i] = games.get(i)[0] + "  ·  " + getString(GpuDriver.uses(this, pkg)
                    ? R.string.game_gpu_panvk_short : R.string.game_gpu_rom_short);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.game_gpu_title)
                .setItems(names, (d, w) -> pickGpu((String) games.get(w)[0], (String) games.get(w)[1]))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pickGpu(String name, String pkg) {
        String[] labels = {getString(R.string.game_gpu_rom), getString(R.string.game_gpu_panvk)};
        TextView note = Ui.text(this, getString(R.string.game_gpu_hint), 14, Ui.pal(this).onSurfaceVar, false);
        note.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 24), 0);
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setSingleChoiceItems(labels, GpuDriver.uses(this, pkg) ? 1 : 0, (d, w) -> {
                    GpuDriver.set(this, pkg, w == 1);
                    d.dismiss();
                })
                .setView(note)
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pickScale(String name, String pkg) {
        String[] labels = new String[GameScale.VALUES.length];
        int sel = 0;
        String cur = GameScale.get(this, pkg);
        for (int i = 0; i < labels.length; i++) {
            labels[i] = i == 0 ? getString(R.string.game_res_full) : GameScale.percent(GameScale.VALUES[i]);
            if (GameScale.VALUES[i].equals(cur)) sel = i;
        }
        String eff = GameScale.effective(this, pkg);
        String msg = "-1".equals(eff) && !"1".equals(cur) ? getString(R.string.game_res_rejected)
                : getString(R.string.game_res_hint);
        TextView note = Ui.text(this, msg, 14, Ui.pal(this).onSurfaceVar, false);
        note.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 24), 0);
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setSingleChoiceItems(labels, sel, (d, w) -> {
                    GameScale.set(this, pkg, GameScale.VALUES[w]);
                    d.dismiss();
                    // Servis sistem melapor nilai berkesan sejurus selepas itu
                    main.postDelayed(() -> checkScale(name, pkg), 1500);
                })
                .setView(note)
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void checkScale(String name, String pkg) {
        if (isFinishing() || isDestroyed()) return;
        String cur = GameScale.get(this, pkg);
        if ("1".equals(cur)) return;
        String eff = GameScale.effective(this, pkg);
        int msg = "-1".equals(eff) ? R.string.game_res_rejected
                : eff == null ? R.string.game_res_pending : R.string.game_res_applied;
        android.widget.Toast.makeText(this, getString(msg), android.widget.Toast.LENGTH_LONG).show();
    }

    private GridLayout.LayoutParams cellLp() {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        return lp;
    }

    private View cell(Drawable icon, String name, String time, Ui.Pal p, boolean addTile) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setMinimumHeight(Ui.dp(this, 48));
        l.setClickable(true);
        int sz = Ui.dp(this, 52);
        if (addTile) {
            TextView plus = Ui.text(this, "+", 26, p.onSecondaryC, false);
            plus.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable bd = new android.graphics.drawable.GradientDrawable();
            bd.setCornerRadius(Ui.dp(this, 16));
            bd.setStroke(Ui.dp(this, 2), Ui.alpha(p.onSecondaryC, 0.5f));
            plus.setBackground(bd);
            l.addView(plus, new LinearLayout.LayoutParams(sz, sz));
        } else {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(icon);
            l.addView(iv, new LinearLayout.LayoutParams(sz, sz));
        }
        TextView t = Ui.text(this, name, 12, p.onSecondaryC, false);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2), 0);
        l.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (time != null) {
            TextView tt = Ui.text(this, time, 11, Ui.alpha(p.onSecondaryC, 0.75f), false);
            tt.setGravity(Gravity.CENTER);
            l.addView(tt, new LinearLayout.LayoutParams(-1, -2));
        }
        return l;
    }

    private String dur(long ms) {
        long m = ms / 60000, h = m / 60;
        return h > 0 ? getString(R.string.game_dur_hm, h, m % 60) : getString(R.string.game_dur_m, m);
    }
}
