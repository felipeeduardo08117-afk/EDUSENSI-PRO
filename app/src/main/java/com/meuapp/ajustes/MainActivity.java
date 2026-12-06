package com.meuapp.ajustes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.MediaPlayer;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.widget.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private final ExecutorService fila = Executors.newSingleThreadExecutor();
    private final Handler tela = new Handler(Looper.getMainLooper());
    private final List<View> controles = new ArrayList<>();
    static final int DESTAQUE = 0xFFE53935; // cor do app
    static final int FUNDO = 0xFF0F0F14, CARTAO = 0xFF1C1C26, BOTAO = 0xFF2D2D3D;

    private LinearLayout raiz, listaJogos;
    private TextView status, log;
    private MediaPlayer musica;
    private SharedPreferences prefs;

    private final Shizuku.OnBinderReceivedListener ligou = this::aoConectar;
    private final Shizuku.OnBinderDeadListener caiu = this::atualizarStatus;
    private final Shizuku.OnRequestPermissionResultListener resposta = (c, r) -> atualizarStatus();

    // Se o app foi reaberto com a resolução reduzida, restaura ao conectar
    private void aoConectar() {
        atualizarStatus();
        String voltar = prefs.getString("restaurar", null);
        if (voltar != null && pronto() && hasWindowFocus()) {
            prefs.edit().remove("restaurar").apply();
            rodar(voltar);
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("config", MODE_PRIVATE);

        LinearLayout base = new LinearLayout(this);
        base.setOrientation(LinearLayout.VERTICAL);
        base.setBackgroundColor(FUNDO);
        base.setFitsSystemWindows(true);
        base.setPadding(32, 24, 32, 0);
        setContentView(base);

        raiz = base;
        TextView topo = texto("EDUSENSI PRO", 26);
        topo.setTextColor(DESTAQUE);
        topo.setTypeface(Typeface.DEFAULT_BOLD);
        status = texto("", 14);
        raiz.addView(criarBotao("Conectar ao Shizuku", this::pedirPermissao));

        raiz.addView(criarBotao("Música: ligar/desligar", () -> {
            boolean ligada = !prefs.getBoolean("musica", true);
            prefs.edit().putBoolean("musica", ligada).apply();
            if (ligada) {
                tocarMusica();
            } else {
                pausarMusica();
            }
        }));

        LinearLayout abas = linha();
        base.addView(abas);
        ScrollView scroll = new ScrollView(this);
        base.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout paginas = new LinearLayout(this);
        paginas.setOrientation(LinearLayout.VERTICAL);
        paginas.setPadding(0, 0, 0, 80);
        scroll.addView(paginas);

        String[] nomes = {"Tela", "Toque", "Jogos", "FPS", "Turbo"};
        LinearLayout[] pagina = new LinearLayout[5];
        Button[] aba = new Button[5];
        for (int i = 0; i < 5; i++) {
            final int n = i;
            pagina[i] = new LinearLayout(this);
            pagina[i].setOrientation(LinearLayout.VERTICAL);
            paginas.addView(pagina[i]);
            aba[i] = criarBotao(nomes[i], () -> {
                for (int k = 0; k < 5; k++) {
                    pagina[k].setVisibility(k == n ? View.VISIBLE : View.GONE);
                    pintar(aba[k], k == n ? DESTAQUE : BOTAO);
                }
                scroll.scrollTo(0, 0);
            });
            aba[i].setTextSize(12);
            aba[i].setPadding(0, 0, 0, 0);
            abas.addView(aba[i], new LinearLayout.LayoutParams(0, -2, 1));
        }

        cartao(pagina[0], "Taxa de atualização");
        grade(new String[]{"Auto", "60 Hz", "90 Hz", "120 Hz"}, new int[]{0, 60, 90, 120}, this::forcarHz);
        botao("Restaurar taxa de atualização", this::restaurarHz);
        texto("Sua tela informa: " + taxasDaTela() + ". O sistema ainda pode baixar a taxa por calor ou bateria.", 12);

        cartao(pagina[0], "DPI");
        EditText dpi = campo("Ex: 440");
        botao("Aplicar DPI", () -> aplicarDpi(dpi.getText().toString()));
        botao("Restaurar DPI", () -> rodar("wm density reset"));

        cartao(pagina[0], "Resolução da tela");
        grade(new String[]{"90%", "80%", "70%"}, new int[]{90, 80, 70}, this::aplicarResolucao);
        grade(new String[]{"50%", "40%", "30%"}, new int[]{50, 40, 30}, this::aplicarResolucao);
        botao("Restaurar resolução e DPI", () -> rodar("wm size reset; wm density reset"));

        cartao(pagina[0], "Saturação");
        barra(0, 100, 100, " %", v -> rodar("cmd color_display set-saturation " + v));
        texto("Sem root só dá para reduzir (100% = normal). Para cores mais fortes, use o Modo de tela do celular.", 12);
        raiz.addView(criarBotao("Abrir configurações de tela",
                () -> startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS))));

        cartao(pagina[1], "Atraso do manter pressionado");
        grade(new String[]{"0,3 s", "0,5 s"}, new int[]{300, 500}, this::atraso);
        grade(new String[]{"1 s", "1,5 s"}, new int[]{1000, 1500}, this::atraso);
        texto("Personalizar", 14);
        barra(200, 1500, 300, " ms", this::atraso);

        cartao(pagina[1], "Velocidade do ponteiro");
        barra(-7, 7, 0, "", v -> rodar("settings put system pointer_speed " + v));

        cartao(pagina[1], "Velocidade de rolagem");
        texto("Cada marca usa um nome diferente. Toque abaixo e mande um print do resultado.", 12);
        botao("Detectar ajustes do mouse", () -> rodar(
                "for t in system secure global; do echo [$t]; settings list $t | grep -iE 'scroll|mouse|pointer|wheel'; done; true"));

        cartao(pagina[2], "Meus jogos");
        botao("Adicionar jogo", this::escolherApp);
        listaJogos = new LinearLayout(this);
        listaJogos.setOrientation(LinearLayout.VERTICAL);
        raiz.addView(listaJogos);

        cartao(pagina[3], "Contador de FPS");
        botao("Ligar contador", this::ligarFps);
        raiz.addView(criarBotao("Desligar contador",
                () -> stopService(new Intent(this, FpsService.class))));
        texto("Tamanho", 14);
        barra(10, 48, prefs.getInt("fps_tamanho", 18), "", v -> {
            prefs.edit().putInt("fps_tamanho", v).apply();
            if (FpsService.ligado) ligarFps();
        });
        texto("Arraste o contador com o dedo para qualquer lugar da tela.", 12);

        cartao(pagina[4], "Limpeza");
        botao("Limpar cache de todos os apps",
                () -> rodar("pm trim-caches 999G && echo Cache limpo"));
        botao("Fechar apps em segundo plano",
                () -> rodar("am kill-all && echo Apps em segundo plano fechados"));

        cartao(pagina[4], "Suspender apps");
        texto("App suspenso não abre nem notifica até ser reativado.", 12);
        botao("Escolher apps para suspender", this::escolherSuspensos);
        botao("Reativar todos os apps", () -> rodar(
                "for p in $(pm list packages -3 | cut -d: -f2); do pm unsuspend $p >/dev/null; done; echo Apps reativados"));

        cartao(pagina[4], "Máximo desempenho");
        texto("Na aba Jogos, toque no jogo e escolha Turbo. Ele libera o limite de 60 FPS do Android 15+ e usa a taxa da aba Tela (padrão 120 Hz; Auto não mexe).", 12);
        botao("Compilar meus jogos (demora, faça 1 vez)", this::compilarJogos);

        cartao(paginas, "Resultado dos comandos");
        log = texto("", 12);
        log.setTextIsSelectable(true);
        aba[0].performClick();

        mostrarJogos();
        Shizuku.addBinderReceivedListenerSticky(ligou);
        Shizuku.addBinderDeadListener(caiu);
        Shizuku.addRequestPermissionResultListener(resposta);
        atualizarStatus();
    }

    // Toca res/raw/musica.mp3 só enquanto o app está na tela
    private void tocarMusica() {
        if (!prefs.getBoolean("musica", true)) return;
        if (musica == null) {
            int id = getResources().getIdentifier("musica", "raw", getPackageName());
            if (id == 0) return; // arquivo ainda não enviado
            musica = MediaPlayer.create(this, id);
            if (musica == null) return;
            musica.setLooping(true);
        }
        musica.start();
    }

    private void pausarMusica() {
        if (musica != null && musica.isPlaying()) musica.pause();
    }

    @Override
    protected void onPause() {
        super.onPause();
        pausarMusica();
    }

    @Override
    protected void onResume() {
        super.onResume();
        tocarMusica();
        String voltar = prefs.getString("restaurar", null);
        if (voltar != null && pronto()) {
            prefs.edit().remove("restaurar").apply();
            rodar(voltar);
        }
        atualizarStatus();
    }

    @Override
    protected void onDestroy() {
        if (musica != null) {
            musica.release();
            musica = null;
        }
        Shizuku.removeBinderReceivedListener(ligou);
        Shizuku.removeBinderDeadListener(caiu);
        Shizuku.removeRequestPermissionResultListener(resposta);
        super.onDestroy();
    }

    // ---------- Shizuku ----------

    private boolean pronto() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    private void pedirPermissao() {
        if (!Shizuku.pingBinder()) {
            aviso("Abra o app Shizuku e toque em Iniciar");
        } else if (!pronto()) {
            Shizuku.requestPermission(1);
        }
        atualizarStatus();
    }

    private void atualizarStatus() {
        boolean ok = pronto();
        status.setText(ok ? "Shizuku ativado ✅" : "Shizuku desativado ❌ (app bloqueado)");
        for (View v : controles) v.setEnabled(ok);
    }

    static String executar(String cmd) {
        try {
            Method m = Shizuku.class.getDeclaredMethod("newProcess",
                    String[].class, String[].class, String.class);
            m.setAccessible(true);
            Process p = (Process) m.invoke(null,
                    new String[]{"sh", "-c", "(" + cmd + ") 2>&1"}, null, null);
            StringBuilder s = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String linha;
                while ((linha = r.readLine()) != null) s.append(linha).append('\n');
            }
            int codigo = p.waitFor();
            return s + (codigo == 0 ? "" : "Erro " + codigo);
        } catch (Exception e) {
            return "Erro: " + e;
        }
    }

    private void rodar(String cmd) {
        if (!pronto()) {
            atualizarStatus();
            aviso("Ative o Shizuku primeiro");
            return;
        }
        fila.execute(() -> {
            String saida = executar(cmd);
            tela.post(() -> log.setText("> " + cmd + "\n" + (saida.isEmpty() ? "OK" : saida)));
        });
    }

    // ---------- Tela ----------

    private int[] ler(String saida, String tipo, String regex) {
        Matcher m = Pattern.compile(tipo + " \\w+: " + regex).matcher(saida);
        if (!m.find()) return null;
        int[] n = new int[m.groupCount()];
        for (int i = 0; i < n.length; i++) n[i] = Integer.parseInt(m.group(i + 1));
        return n;
    }

    private void aplicarDpi(String texto) {
        if (!pronto()) return;
        int novo;
        try {
            novo = Integer.parseInt(texto.trim());
        } catch (NumberFormatException e) {
            aviso("Digite um número");
            return;
        }
        fila.execute(() -> {
            String s = executar("wm density");
            int[] fisico = ler(s, "Physical", "(\\d+)");
            if (fisico == null) {
                tela.post(() -> log.setText(s));
                return;
            }
            int min = fisico[0] * 7 / 10, max = fisico[0] * 14 / 10;
            if (novo < min || novo > max) {
                tela.post(() -> aviso("Use um DPI entre " + min + " e " + max));
                return;
            }
            int[] antes = ler(s, "Override", "(\\d+)");
            String voltar = antes == null ? "wm density reset" : "wm density " + antes[0];
            tela.post(() -> comConfirmacao("wm density " + novo, voltar));
        });
    }

    private void aplicarResolucao(int porcento) {
        if (!pronto()) return;
        fila.execute(() -> {
            String s = executar("wm size; wm density");
            int[] tam = ler(s, "Physical", "(\\d+)x(\\d+)");
            int[] den = ler(s, "Physical", "(\\d+)(?!\\d|x)");
            if (tam == null || den == null) {
                tela.post(() -> log.setText(s));
                return;
            }
            int[] tamAntes = ler(s, "Override", "(\\d+)x(\\d+)");
            int[] denAntes = ler(s, "Override", "(\\d+)(?!\\d|x)");
            int l = tam[0] * porcento / 100 / 2 * 2;
            int a = tam[1] * porcento / 100 / 2 * 2;
            String novo = "wm size " + l + "x" + a + "; wm density " + (den[0] * porcento / 100);
            String voltar = (tamAntes == null ? "wm size reset" : "wm size " + tamAntes[0] + "x" + tamAntes[1])
                    + "; " + (denAntes == null ? "wm density reset" : "wm density " + denAntes[0]);
            tela.post(() -> comConfirmacao(novo, voltar));
        });
    }

    // Se não confirmar em 10 segundos, volta sozinho
    private void comConfirmacao(String novo, String voltar) {
        rodar(novo);
        final boolean[] decidido = {false};
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Manter esta configuração?")
                .setMessage("Volta sozinho em 10 segundos.")
                .setCancelable(false)
                .setPositiveButton("Manter", (x, y) -> decidido[0] = true)
                .setNegativeButton("Voltar", (x, y) -> {
                    decidido[0] = true;
                    rodar(voltar);
                })
                .show();
        tela.postDelayed(() -> {
            if (!decidido[0]) {
                rodar(voltar);
                if (!isFinishing()) d.dismiss();
            }
        }, 10000);
    }

    private void atraso(int ms) {
        rodar("settings put secure long_press_timeout " + ms);
    }

    private void ligarFps() {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        fila.execute(() -> {
            String saida = executar("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow");
            tela.postDelayed(() -> {
                if (Settings.canDrawOverlays(this)) {
                    startForegroundService(new Intent(this, FpsService.class));
                } else {
                    log.setText(saida);
                    aviso("Permita aparecer sobre outros apps");
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                }
            }, 500);
        });
    }

    private Set<String> jogos() {
        return new TreeSet<>(prefs.getStringSet("jogos", new HashSet<>()));
    }

    private String nome(String pacote) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pacote, 0)).toString();
        } catch (Exception e) {
            return pacote;
        }
    }

    private void escolherApp() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        TreeMap<String, String> apps = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ResolveInfo r : getPackageManager().queryIntentActivities(i, 0)) {
            String pacote = r.activityInfo.packageName;
            if (!pacote.equals(getPackageName())) {
                apps.put(r.loadLabel(getPackageManager()) + "\n" + pacote, pacote);
            }
        }
        String[] nomes = apps.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("Escolha o jogo")
                .setItems(nomes, (d, n) -> {
                    Set<String> s = jogos();
                    s.add(apps.get(nomes[n]));
                    prefs.edit().putStringSet("jogos", s).apply();
                    mostrarJogos();
                })
                .show();
    }

    private void mostrarJogos() {
        listaJogos.removeAllViews();
        for (String pacote : jogos()) {
            listaJogos.addView(criarBotao(nome(pacote), () -> menuJogo(pacote)));
        }
    }

    private void menuJogo(String pacote) {
        int res = prefs.getInt("res_" + pacote, 100);
        String[] opcoes = {"Jogar", "Turbo: otimizar e jogar", "Resolução ao jogar (" + res + "%)",
                "Restaurar jogo", "Remover da lista"};
        new AlertDialog.Builder(this)
                .setTitle(nome(pacote))
                .setItems(opcoes, (d, n) -> {
                    if (n == 0) jogar(pacote, false);
                    if (n == 1) jogar(pacote, true);
                    if (n == 2) escolherResolucao(pacote);
                    if (n == 3) restaurarJogo(pacote);
                    if (n == 4) {
                        Set<String> s = jogos();
                        s.remove(pacote);
                        prefs.edit().putStringSet("jogos", s).apply();
                        mostrarJogos();
                    }
                })
                .show();
    }

    private void escolherResolucao(String pacote) {
        int[] valores = {100, 90, 80, 70, 60, 50, 40, 30};
        String[] nomes = {"Normal", "90%", "80%", "70%", "60%", "50%", "40%", "30%"};
        new AlertDialog.Builder(this)
                .setTitle("Resolução ao jogar")
                .setItems(nomes, (d, n) -> {
                    prefs.edit().putInt("res_" + pacote, valores[n]).apply();
                    aviso("Salvo. Toque em Jogar. Ao voltar para este app, a tela é restaurada.");
                })
                .show();
    }

    private String taxasDaTela() {
        TreeSet<Integer> taxas = new TreeSet<>();
        for (Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes()) {
            taxas.add(Math.round(m.getRefreshRate()));
        }
        return taxas + " Hz";
    }

    private String comandoHz(int hz) {
        int modo = hz >= 120 ? 2 : (hz > 60 ? 1 : 0);
        return "settings put secure refresh_rate_mode " + modo
                + "; settings put system peak_refresh_rate " + hz + ".0"
                + "; settings put system min_refresh_rate " + hz + ".0; ";
    }

    // Guarda o modo original do aparelho antes da primeira mudança
    private void guardarModoOriginal() {
        if (!prefs.contains("modo_original")) {
            prefs.edit().putString("modo_original",
                    executar("settings get secure refresh_rate_mode").trim()).apply();
        }
    }

    private void forcarHz(int hz) {
        if (!pronto()) return;
        if (hz == 0) {
            restaurarHz();
            return;
        }
        prefs.edit().putInt("hz", hz).apply();
        fila.execute(() -> {
            guardarModoOriginal();
            String saida = executar(comandoHz(hz) + "echo Taxa pedida: " + hz + " Hz");
            tela.post(() -> log.setText(saida));
        });
    }

    private void restaurarHz() {
        String original = prefs.getString("modo_original", "");
        String modo = original.matches("\\d+")
                ? "settings put secure refresh_rate_mode " + original + "; " : "";
        prefs.edit().putInt("hz", 0).remove("modo_original").apply();
        rodar(modo + "settings delete system peak_refresh_rate; settings delete system min_refresh_rate");
    }

    private void compilarJogos() {
        StringBuilder cmd = new StringBuilder();
        for (String pacote : jogos()) {
            cmd.append("cmd package compile -m speed -f ").append(pacote).append("; ");
        }
        if (cmd.length() == 0) {
            aviso("Adicione um jogo primeiro");
            return;
        }
        aviso("Compilando, pode levar alguns minutos");
        rodar(cmd.toString());
    }

    private void escolherSuspensos() {
        String teclado = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.DEFAULT_INPUT_METHOD);
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        TreeMap<String, String> apps = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ResolveInfo r : getPackageManager().queryIntentActivities(i, 0)) {
            String pacote = r.activityInfo.packageName;
            boolean sistema = (r.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (sistema || pacote.equals(getPackageName())
                    || pacote.equals("moe.shizuku.privileged.api")
                    || (teclado != null && teclado.startsWith(pacote + "/"))
                    || jogos().contains(pacote)) {
                continue;
            }
            apps.put(r.loadLabel(getPackageManager()) + "\n" + pacote, pacote);
        }
        String[] nomes = apps.keySet().toArray(new String[0]);
        boolean[] marcados = new boolean[nomes.length];
        new AlertDialog.Builder(this)
                .setTitle("Suspender quais apps?")
                .setMultiChoiceItems(nomes, marcados, (d, n, m) -> marcados[n] = m)
                .setPositiveButton("Suspender", (d, w) -> {
                    StringBuilder cmd = new StringBuilder();
                    for (int n = 0; n < nomes.length; n++) {
                        if (marcados[n]) {
                            cmd.append("pm suspend --user 0 ").append(apps.get(nomes[n])).append("; ");
                        }
                    }
                    if (cmd.length() > 0) rodar(cmd.toString());
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private boolean temModoJogo() {
        if (Build.VERSION.SDK_INT >= 31) return true;
        aviso("Precisa de Android 12 ou mais novo");
        return false;
    }

    private void restaurarJogo(String pacote) {
        prefs.edit().remove("res_" + pacote).apply();
        if (temModoJogo()) {
            rodar("device_config delete game_overlay " + pacote
                    + "; cmd game mode standard " + pacote
                    + "; am force-stop " + pacote);
        }
    }

    private void jogar(String pacote, boolean turbo) {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        Intent i = getPackageManager().getLaunchIntentForPackage(pacote);
        if (i == null) {
            aviso("Jogo não encontrado");
            return;
        }
        int res = prefs.getInt("res_" + pacote, 100);
        fila.execute(() -> {
            StringBuilder cmd = new StringBuilder();
            String voltar = null;
            if (turbo || res < 100) {
                cmd.append("am force-stop ").append(pacote).append("; ");
            }
            if (turbo) {
                int hz = prefs.getInt("hz", 120);
                if (hz > 0) {
                    guardarModoOriginal();
                    cmd.append(comandoHz(hz));
                }
                // tira limites de FPS: padrão de 60 do Android 15+ e ajustes por jogo
                cmd.append("setprop debug.graphics.game_default_frame_rate.disabled true; ")
                        .append("device_config delete game_overlay ").append(pacote).append("; ")
                        .append("cmd power set-mode 0; am kill-all; ")
                        .append("am set-standby-bucket ").append(pacote).append(" active; ")
                        .append("dumpsys deviceidle whitelist +").append(pacote).append("; ");
                if (Build.VERSION.SDK_INT >= 31) {
                    cmd.append("cmd game mode performance ").append(pacote).append("; ");
                }
            }
            if (res < 100) {
                String s = executar("wm size; wm density");
                int[] tam = ler(s, "Physical", "(\\d+)x(\\d+)");
                int[] den = ler(s, "Physical", "(\\d+)(?!\\d|x)");
                if (tam != null && den != null) {
                    int[] tamAntes = ler(s, "Override", "(\\d+)x(\\d+)");
                    int[] denAntes = ler(s, "Override", "(\\d+)(?!\\d|x)");
                    voltar = (tamAntes == null ? "wm size reset" : "wm size " + tamAntes[0] + "x" + tamAntes[1])
                            + "; " + (denAntes == null ? "wm density reset" : "wm density " + denAntes[0]);
                    cmd.append("wm size ").append(tam[0] * res / 100 / 2 * 2).append("x")
                            .append(tam[1] * res / 100 / 2 * 2)
                            .append("; wm density ").append(den[0] * res / 100).append("; ");
                }
            }
            String saida = cmd.length() == 0 ? "" : executar(cmd.toString());
            String restaurar = voltar;
            tela.postDelayed(() -> {
                // não troca o valor original se já havia uma restauração pendente
                if (restaurar != null && !prefs.contains("restaurar")) {
                    prefs.edit().putString("restaurar", restaurar).apply();
                }
                log.setText(saida);
                startActivity(i);
            }, 100);
        });
    }

    private TextView texto(String s, int tamanho) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(tamanho);
        t.setTextColor(Color.WHITE);
        t.setPadding(0, 8, 0, 8);
        raiz.addView(t);
        return t;
    }

    private void cartao(LinearLayout pai, String titulo) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(32, 24, 32, 32);
        pintar(c, CARTAO);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = 28;
        pai.addView(c, p);
        raiz = c;
        TextView t = texto(titulo, 18);
        t.setTextColor(DESTAQUE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
    }

    private LinearLayout linha() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private void pintar(View v, int cor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(cor);
        g.setCornerRadius(28);
        v.setBackground(g);
    }

    private Button criarBotao(String s, Runnable acao) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        pintar(b, BOTAO);
        b.setOnClickListener(v -> acao.run());
        // animação: encolhe ao tocar e volta ao soltar
        b.setOnTouchListener((v, e) -> {
            int toque = e.getActionMasked();
            if (toque == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.93f).scaleY(0.93f).alpha(0.8f).setDuration(70).start();
            } else if (toque == MotionEvent.ACTION_UP || toque == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start();
            }
            return false;
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(6, 8, 6, 8);
        b.setLayoutParams(p);
        return b;
    }

    private void grade(String[] nomes, int[] valores, Valor acao) {
        LinearLayout l = linha();
        raiz.addView(l);
        for (int i = 0; i < nomes.length; i++) {
            final int valor = valores[i];
            Button b = criarBotao(nomes[i], () -> acao.usar(valor));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMargins(6, 8, 6, 8);
            l.addView(b, p);
            controles.add(b);
        }
    }

    private EditText campo(String dica) {
        EditText e = new EditText(this);
        e.setHint(dica);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.GRAY);
        raiz.addView(e);
        return e;
    }

    private void botao(String s, Runnable acao) {
        Button b = criarBotao(s, acao);
        raiz.addView(b);
        controles.add(b);
    }

    interface Valor {
        void usar(int v);
    }

    private void barra(int min, int max, int inicial, String unidade, Valor acao) {
        TextView t = texto(inicial + unidade, 14);
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(inicial - min);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar x, int p, boolean u) {
                t.setText((p + min) + unidade);
            }
            public void onStartTrackingTouch(SeekBar x) {}
            public void onStopTrackingTouch(SeekBar x) {
                acao.usar(x.getProgress() + min);
            }
        });
        raiz.addView(s);
        controles.add(s);
    }

    private void aviso(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
