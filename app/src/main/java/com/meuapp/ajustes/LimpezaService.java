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

    // O que cada opção do Mobilador faz para voltar ao original
    static final java.util.LinkedHashMap<String, String> DESLIGAR = new java.util.LinkedHashMap<>();
    static final String SCAN_VOLTA =
            "v=$(getprop debug.edu.ws); if [ -z \"$v\" ] || [ \"$v\" = null ]; "
            + "then settings delete global wifi_scan_always_enabled; "
            + "else settings put global wifi_scan_always_enabled $v; fi; "
            + "v=$(getprop debug.edu.bs); if [ -z \"$v\" ] || [ \"$v\" = null ]; "
            + "then settings delete global ble_scan_always_enabled; "
            + "else settings put global ble_scan_always_enabled $v; fi; "
            + "setprop debug.edu.ws ''; setprop debug.edu.bs ''";

    static {
        DESLIGAR.put("anim", "settings put global window_animation_scale 1.0; "
                + "settings put global transition_animation_scale 1.0; "
                + "settings put global animator_duration_scale 1.0; ");
        DESLIGAR.put("energia", "settings put global adaptive_battery_management_enabled 1; ");
        DESLIGAR.put("fixo", "cmd power set-fixed-performance-mode-enabled false; ");
        DESLIGAR.put("freezer", "settings delete global cached_apps_freezer; ");
        DESLIGAR.put("blur", "settings put global disable_window_blurs 0; ");
        DESLIGAR.put("logativ", "settings put global activity_starts_logging_enabled 1; ");
        DESLIGAR.put("looper", "cmd looper_stats enable; ");
        DESLIGAR.put("scan", SCAN_VOLTA + "; ");
        DESLIGAR.put("wifi", "cmd wifi force-low-latency-mode disabled; ");
        DESLIGAR.put("dnd", "cmd notification set_dnd off; ");
        DESLIGAR.put("dados", "cmd netpolicy set restrict-background false; ");
        DESLIGAR.put("limite_bg", "settings delete global background_process_limit; ");
        DESLIGAR.put("gms_bg", "cmd appops set com.google.android.gms RUN_ANY_IN_BACKGROUND allow; ");
    }

    // Desliga todos os filtros de cor
    static final String FILTRO_OFF = "settings put secure accessibility_display_daltonizer_enabled 0; "
            + "settings put secure accessibility_display_inversion_enabled 0; "
            + "settings put secure night_display_activated 0; "
            + "settings put system blue_light_filter 0; ";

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
                    SharedPreferences p = getSharedPreferences("config", MODE_PRIVATE);
                    String cmd = restaurar(this, p, true);
                    if (!cmd.isEmpty()) MainActivity.executar(cmd);
                    p.edit().putBoolean("sujo", false).apply();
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
    static String restaurar(android.content.Context context, SharedPreferences p, boolean protegerAberto) {
        StringBuilder c = new StringBuilder();
        SharedPreferences.Editor e = p.edit();

        // Só devolve o celular ao padrão enquanto o app está fechado; NÃO esquece o que você
        // queria ligado (isso fica guardado em "opt_X") — o MainActivity reaplica sozinho
        // quando você abre o app de novo.
        for (Map.Entry<String, String> d : DESLIGAR.entrySet()) {
            // animação fica como está (zero): não volta ao padrão ao fechar
            if (d.getKey().equals("anim")) continue;
            if (p.getBoolean("opt_" + d.getKey(), false)) {
                c.append(d.getValue());
            }
        }
        if (p.getBoolean("opt_doze_jogos", false)) {
            Set<String> jogosSalvos = new HashSet<>(p.getStringSet("jogos", new HashSet<>()));
            for (String pacote : jogosSalvos) c.append("dumpsys deviceidle whitelist -").append(pacote).append("; ");
        }
        if (p.getBoolean("opt_miui_vivo", false) && context != null) {
            c.append("dumpsys deviceidle whitelist -").append(context.getPackageName()).append("; ");
        }
        if (p.getInt("filtro", 0) != 0) {
            c.append(FILTRO_OFF);
            e.putInt("filtro", 0);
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
        Set<String> restritos = new HashSet<>(p.getStringSet("rest_bat", new HashSet<>()));
        for (String pacote : restritos) {
            c.append(MainActivity.comandoRestricao(pacote, false));
            e.putBoolean("rest_" + pacote, false);
        }
        e.remove("rest_bat");
        Set<String> suspensos = new HashSet<>(p.getStringSet("susp_ativos", new HashSet<>()));
        for (String pacote : suspensos) {
            c.append("pm unsuspend --user 0 ").append(pacote).append("; ");
        }
        e.remove("susp_ativos");
        Set<String> drivers = new HashSet<>(p.getStringSet("drv_ativos", new HashSet<>()));
        for (String pacote : drivers) {
            MainActivity.driverAplicar(pacote, 0);
            e.remove("drv_" + pacote);
        }
        e.remove("drv_ativos");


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
