
package com.meuapp.ajustes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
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
    private LinearLayout raiz, listaJogos;
    private TextView status, log;
    private SharedPreferences prefs;
    private boolean saturacaoDeJogo = false;

    private final Shizuku.OnBinderReceivedListener ligou = this::atualizarStatus;
    private final Shizuku.OnBinderDeadListener caiu = this::atualizarStatus;
    private final Shizuku.OnRequestPermissionResultListener resposta = (c, r) -> atualizarStatus();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("config", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setPadding(40, 40, 40, 80);
        scroll.addView(raiz);
        setContentView(scroll);

        status = texto("", 18);
        Button permissao = new Button(this);
        permissao.setText("Conectar ao Shizuku");
        permissao.setOnClickListener(v -> pedirPermissao());
        raiz.addView(permissao);

        titulo("DPI");
        EditText dpi = campo("Ex: 440");
        botao("Aplicar DPI", () -> aplicarDpi(dpi.getText().toString()));
        botao("Restaurar DPI", () -> rodar("wm density reset"));

        titulo("Resolução da tela");
        for (int p : new int[]{90, 80, 70}) {
            botao("Resolução " + p + "%", () -> aplicarResolucao(p));
        }
        botao("Restaurar resolução e DPI", () -> rodar("wm size reset; wm density reset"));

        titulo("Atraso do toque (tocar e segurar)");
        barra(200, 1000, 400, " ms", v -> rodar("settings put secure long_press_timeout " + v));

        titulo("Velocidade do ponteiro (mouse/touchpad)");
        barra(-7, 7, 0, "", v -> rodar("settings put system pointer_speed " + v));

        titulo("Saturação da tela");
        barra(50, 200, 100, " %", v -> saturar(v));

        titulo("Meus jogos");
        botao("Adicionar jogo", this::escolherApp);
        listaJogos = new LinearLayout(this);
        listaJogos.setOrientation(LinearLayout.VERTICAL);
        raiz.addView(listaJogos);

        titulo("Resultado dos comandos");
        log = texto("", 12);
        log.setTextIsSelectable(true);

        mostrarJogos();
        Shizuku.addBinderReceivedListenerSticky(ligou);
        Shizuku.addBinderDeadListener(caiu);
        Shizuku.addRequestPermissionResultListener(resposta);
        atualizarStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (saturacaoDeJogo && pronto()) {
            saturacaoDeJogo = false;
            saturar(100);
        }
        atualizarStatus();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(ligou);
        Shizuku.removeBinderDeadListener(caiu);
        Shizuku.removeRequestPermissionResultListener(resposta);
        super.onDestroy();
    }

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

    private String executar(String cmd) {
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

    private void saturar(int porcento) {
        rodar("service call SurfaceFlinger 1022 f " + (porcento / 100f));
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
            Button b = new Button(this);
            b.setText(nome(pacote));
            b.setOnClickListener(v -> menuJogo(pacote));
            listaJogos.addView(b);
        }
    }

    private void menuJogo(String pacote) {
        String[] opcoes = {"Jogar", "Prioridade de desempenho", "Resolução 90%", "Resolução 80%",
                "Resolução 70%", "Saturação normal", "Saturação 130%", "Saturação 160%",
                "Restaurar jogo", "Remover da lista"};
        new AlertDialog.Builder(this)
                .setTitle(nome(pacote))
                .setItems(opcoes, (d, n) -> {
                    if (n == 0) jogar(pacote);
                    if (n == 1) desempenho(pacote);
                    if (n >= 2 && n <= 4) reduzir(pacote, new String[]{"0.9", "0.8", "0.7"}[n - 2]);
                    if (n >= 5 && n <= 7) {
                        prefs.edit().putInt("sat_" + pacote, new int[]{100, 130, 160}[n - 5]).apply();
                        aviso("Salvo");
                    }
                    if (n == 8) restaurarJogo(pacote);
                    if (n == 9) {
                        Set<String> s = jogos();
                        s.remove(pacote);
                        prefs.edit().putStringSet("jogos", s).apply();
                        mostrarJogos();
                    }
                })
                .show();
    }

    private boolean temModoJogo() {
        if (Build.VERSION.SDK_INT >= 31) return true;
        aviso("Precisa de Android 12 ou mais novo");
        return false;
    }

    private void desempenho(String pacote) {
        if (temModoJogo()) {
            rodar("cmd game mode performance " + pacote
                    + "; cmd package compile -m speed -f " + pacote);
        }
    }

    private void reduzir(String pacote, String fator) {
        if (temModoJogo()) {
            rodar("device_config put game_overlay " + pacote + " mode=2,downscaleFactor=" + fator
                    + "; cmd game mode performance " + pacote
                    + "; am force-stop " + pacote);
        }
    }

    private void restaurarJogo(String pacote) {
        prefs.edit().remove("sat_" + pacote).apply();
        if (temModoJogo()) {
            rodar("device_config delete game_overlay " + pacote
                    + "; cmd game mode standard " + pacote
                    + "; am force-stop " + pacote);
        }
    }

    private void jogar(String pacote) {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        Intent i = getPackageManager().getLaunchIntentForPackage(pacote);
        if (i == null) {
            aviso("Jogo não encontrado");
            return;
        }
        int sat = prefs.getInt("sat_" + pacote, 100);
        if (sat != 100) {
            saturar(sat);
            saturacaoDeJogo = true;
        }
        startActivity(i);
    }

    private TextView texto(String s, int tamanho) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(tamanho);
        raiz.addView(t);
        return t;
    }

    private void titulo(String s) {
        texto(s, 20).setPadding(0, 48, 0, 12);
    }

    private EditText campo(String dica) {
        EditText e = new EditText(this);
        e.setHint(dica);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        raiz.addView(e);
        return e;
    }

    private void botao(String s, Runnable acao) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(v -> acao.run());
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
