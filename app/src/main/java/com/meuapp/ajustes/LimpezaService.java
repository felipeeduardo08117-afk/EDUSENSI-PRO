package com.meuapp.ajustes;

import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.IBinder;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import rikka.shizuku.Shizuku;

// Fica de prontidão: quando o Edusensi é fechado (tirado dos recentes), devolve o que foi ligado
public class LimpezaService extends Service {

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent raiz) {
        Thread t = new Thread(() -> {
            try {
                if (Shizuku.pingBinder()
                        && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    String cmd = restaurar(getSharedPreferences("config", MODE_PRIVATE), true);
                    if (!cmd.isEmpty()) MainActivity.executar(cmd);
                }
            } catch (Exception ignorado) {
            }
        });
        t.start();
        try {
            t.join(8000);
        } catch (InterruptedException ignorado) {
        }
        stopSelf();
    }

    // Monta os comandos que devolvem tudo ao original e limpa o que foi guardado.
    // protegerAberto: não mexe no downscale de um jogo que está na tela (isso fecharia o jogo)
    static String restaurar(SharedPreferences p, boolean protegerAberto) {
        StringBuilder c = new StringBuilder();
        SharedPreferences.Editor e = p.edit();

        if (p.getBoolean("opt_anim", false)) {
            c.append("settings put global window_animation_scale 1.0; "
                    + "settings put global transition_animation_scale 1.0; "
                    + "settings put global animator_duration_scale 1.0; ");
            e.putBoolean("opt_anim", false);
        }
        if (p.getBoolean("opt_energia", false)) {
            c.append("settings put global adaptive_battery_management_enabled 1; ");
            e.putBoolean("opt_energia", false);
        }
        if (p.getInt("hz", -1) > 0) {
            String original = p.getString("modo_original", "");
            if (original.matches("\\d+")) {
                c.append("settings put secure refresh_rate_mode ").append(original).append("; ");
            }
            c.append("settings delete system peak_refresh_rate; "
                    + "settings delete system min_refresh_rate; ");
            e.remove("hz").remove("modo_original");
        }
        Set<String> bateria = new HashSet<>(p.getStringSet("bat_ativos", new HashSet<>()));
        for (String pacote : bateria) {
            c.append(MainActivity.comandoBateria(pacote, false));
            e.putBoolean("bat_" + pacote, false);
        }
        e.remove("bat_ativos");

        String foco = "";
        boolean temDownscale = false;
        for (String chave : p.getAll().keySet()) {
            if (chave.startsWith("down_ok_")) temDownscale = true;
        }
        if (protegerAberto && temDownscale) {
            foco = MainActivity.executar("dumpsys window | grep -m1 mCurrentFocus");
        }
        for (Map.Entry<String, ?> en : p.getAll().entrySet()) {
            if (!en.getKey().startsWith("down_ok_")) continue;
            String pacote = en.getKey().substring("down_ok_".length());
            if (protegerAberto && foco.contains(pacote)) continue;
            c.append("am compat reset-all ").append(pacote).append("; ");
            e.remove(en.getKey());
        }
        e.apply();
        return c.toString();
    }
}
