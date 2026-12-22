package com.meuapp.ajustes;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    static final int ROXO = 0xFFB06CFF;
    static final int ROXO_ESCURO = 0xFF7C3AED;
    static final int ROXO_CLARO = 0xFFC084FC;
    static final int LILAS = 0xFFE9D5FF;
    static final int TEXTO = 0xFFF5F3FF;
    static final int SUB = 0xFFA99CC4;
    static final int CARTAO = 0xE6161022;
    static final int VERDE = 0xFF4ADE80;
    static final int AMBAR = 0xFFFBBF24;

    // Comandos rodam em fila, uma vez de cada vez, para não travar a tela
    private static final ExecutorService fila = Executors.newSingleThreadExecutor();
    // Apps que nunca são fechados, suspensos ou reativados por aqui
    private static final String[] PROTEGIDOS = {
            "com.meuapp.ajustes", "me.piebridge.brevent", "moe.shizuku.privileged.api"};

    interface OnInt { void mudou(int v); }
    interface OnBool { void mudou(boolean v); }

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private FrameLayout raiz, conteudo;
    private FundoView fundo;
    private View veu;
    private TextView estado, terminal, ramTexto, contagemDpi, escolhaTexto;
    private LinearLayout listaApps, confirmaDpi;
    private String abaAtual = "tela";
    private int segundosDpi;
    private int resPx;
    private String filtroApps = "uso";
    private final Map<String, Button> botoesFiltro = new HashMap<>();
    private final Map<String, String> nomesApps = new HashMap<>();

    // Atualiza a lista de apps rodando a cada 3 segundos, enquanto a aba Limpeza está aberta
    private final Runnable atualizaAuto = new Runnable() {
        @Override
        public void run() {
            if ("limpeza".equals(abaAtual)) atualizarApps(false);
            ui.postDelayed(this, 3000);
        }
    };

    private final Map<String, LinearLayout> areas = new HashMap<>();
    private final Map<String, List<View>> cartoes = new HashMap<>();
    private final Map<String, View> paginas = new HashMap<>();
    private final Map<String, LinearLayout> botoesMenu = new HashMap<>();
    private final Map<String, TextView> textosMenu = new HashMap<>();
    private final Map<String, ImageView> iconesMenu = new HashMap<>();
    private final Map<String, Switch> opcoesDesempenho = new LinkedHashMap<>();
    private final List<String> todosPacotes = new ArrayList<>();
    private final Set<String> emUso = new HashSet<>();
    private final Set<String> selecionados = new HashSet<>();

    private final Runnable tickDpi = new Runnable() {
        @Override
        public void run() {
            segundosDpi--;
            if (contagemDpi != null) {
                contagemDpi.setText("Volta sozinho em " + segundosDpi + " s se não confirmar.");
            }
            if (segundosDpi <= 0) reverterDpi();
            else ui.postDelayed(this, 1000);
        }
    };

    private final Shizuku.OnBinderReceivedListener ligou = this::atualizarStatus;
    private final Shizuku.OnBinderDeadListener caiu = this::atualizarStatus;
    private final Shizuku.OnRequestPermissionResultListener resposta = (c, r) -> atualizarStatus();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("config", MODE_PRIVATE);
        resPx = prefs.getInt("res_px", 1080);
        montarTela();
        Shizuku.addBinderReceivedListenerSticky(ligou);
        Shizuku.addBinderDeadListener(caiu);
        Shizuku.addRequestPermissionResultListener(resposta);
        ui.postDelayed(atualizaAuto, 3000);
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(ligou);
        Shizuku.removeBinderDeadListener(caiu);
        Shizuku.removeRequestPermissionResultListener(resposta);
        if (fundo != null) fundo.removeCallbacks(fundo.passo);
        ui.removeCallbacks(tickDpi);
        ui.removeCallbacks(atualizaAuto);
        super.onDestroy();
    }

    // Girar o celular: o app remonta a tela para o novo formato (em pé ou deitado)
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        montarTela();
    }

    // ------------------------------------------------------------------
    // Montagem da tela
    // ------------------------------------------------------------------

    private void montarTela() {
        if (fundo != null) fundo.removeCallbacks(fundo.passo);
        areas.clear();
        cartoes.clear();
        paginas.clear();
        botoesMenu.clear();
        textosMenu.clear();
        iconesMenu.clear();
        opcoesDesempenho.clear();

        raiz = new FrameLayout(this);
        raiz.setBackgroundColor(0xFF0A0712);
        fundo = new FundoView(this);
        raiz.addView(fundo, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout linha = new LinearLayout(this);
        linha.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout menu = montarMenu();
        linha.addView(menu, new LinearLayout.LayoutParams(dp(paisagem() ? 200 : 108), -1));
        conteudo = new FrameLayout(this);
        linha.addView(conteudo, new LinearLayout.LayoutParams(0, -1, 1f));
        raiz.addView(linha, new FrameLayout.LayoutParams(-1, -1));

        paginaTela();
        paginaDesempenho();
        paginaLimpeza();
        reorganizar();

        veu = montarVeu();
        raiz.addView(veu, new FrameLayout.LayoutParams(-1, -1));
        setContentView(raiz);
        selecionarAba(abaAtual);
        atualizarStatus();
    }

    private LinearLayout montarMenu() {
        LinearLayout m = new LinearLayout(this);
        m.setOrientation(LinearLayout.VERTICAL);
        m.setGravity(Gravity.CENTER_HORIZONTAL);
        m.setPadding(dp(6), dp(16), dp(6), dp(16));
        m.setBackgroundColor(0xE00B0713);

        TextView logo = texto("E", 22, true, Color.WHITE);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(fundoBotao(ROXO_ESCURO));
        LinearLayout.LayoutParams lpLogo = new LinearLayout.LayoutParams(dp(46), dp(46));
        lpLogo.gravity = Gravity.CENTER_HORIZONTAL;
        m.addView(logo, lpLogo);

        TextView marca = texto("EDUSENSI", 11, true, TEXTO);
        marca.setGravity(Gravity.CENTER);
        m.addView(marca);
        TextView pro = texto("PRO", 9, true, LILAS);
        pro.setGravity(Gravity.CENTER);
        m.addView(pro);

        addBotaoMenu(m, "tela", "Tela", R.drawable.ic_tela);
        addBotaoMenu(m, "desempenho", "Desempenho", R.drawable.ic_desempenho);
        addBotaoMenu(m, "limpeza", "Limpeza", R.drawable.ic_limpeza);

        View espaco = new View(this);
        m.addView(espaco, new LinearLayout.LayoutParams(1, 0, 1f));

        estado = texto("● Shizuku\nnão conectado", 11, true, AMBAR);
        estado.setGravity(Gravity.CENTER);
        estado.setLineSpacing(0, 1.15f);
        estado.setPadding(dp(8), dp(10), dp(8), dp(10));
        estado.setBackground(fundoArred(0x22FBBF24, 16, 0x66FBBF24));
        estado.setOnClickListener(v -> {
            animarToque(v);
            pedirPermissao();
        });
        LinearLayout.LayoutParams lpEstado = new LinearLayout.LayoutParams(-1, -2);
        lpEstado.setMargins(0, 0, 0, 0);
        m.addView(estado, lpEstado);
        return m;
    }

    private void addBotaoMenu(LinearLayout m, String chave, String nome, int icone) {
        boolean pais = paisagem();
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(pais ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(pais ? 14 : 2), dp(12), dp(pais ? 14 : 2), dp(12));
        b.setClickable(true);
        b.setOnClickListener(v -> {
            animarToque(v);
            selecionarAba(chave);
        });

        ImageView iv = new ImageView(this);
        iv.setImageResource(icone);
        int tam = dp(pais ? 22 : 24);
        b.addView(iv, new LinearLayout.LayoutParams(tam, tam));

        TextView t = texto(nome, pais ? 14 : 11, true, SUB);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.setMargins(pais ? dp(12) : 0, pais ? 0 : dp(4), 0, 0);
        b.addView(t, tp);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.setMargins(0, dp(8), 0, 0);
        m.addView(b, bp);

        botoesMenu.put(chave, b);
        textosMenu.put(chave, t);
        iconesMenu.put(chave, iv);
    }

    private void selecionarAba(String chave) {
        if (!pronto()) {
            if (veu != null) veu.setVisibility(View.VISIBLE);
            return;
        }
        abaAtual = chave;
        for (Map.Entry<String, View> e : paginas.entrySet()) {
            e.getValue().setVisibility(e.getKey().equals(chave) ? View.VISIBLE : View.GONE);
        }
        for (String k : botoesMenu.keySet()) {
            boolean on = k.equals(chave);
            botoesMenu.get(k).setBackground(on ? fundoBotao(ROXO_ESCURO) : null);
            textosMenu.get(k).setTextColor(on ? Color.WHITE : SUB);
            iconesMenu.get(k).setColorFilter(on ? Color.WHITE : SUB);
        }
        if (veu != null) veu.setVisibility(View.GONE);
        if ("limpeza".equals(chave)) atualizarApps(false);
    }

    private LinearLayout novaPagina(String chave, String titulo, String subtitulo) {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(18), dp(18), dp(40));
        col.addView(texto(titulo, 24, true, TEXTO));
        TextView s = texto(subtitulo, 13, false, SUB);
        s.setPadding(0, dp(4), 0, dp(14));
        col.addView(s);
        LinearLayout area = new LinearLayout(this);
        col.addView(area, new LinearLayout.LayoutParams(-1, -2));
        sv.addView(col);
        conteudo.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        sv.setVisibility(View.GONE);
        paginas.put(chave, sv);
        areas.put(chave, area);
        cartoes.put(chave, new ArrayList<>());
        return area;
    }

    // Em pé: uma coluna. Deitado: duas colunas lado a lado.
    private void reorganizar() {
        boolean pais = paisagem();
        int n = pais ? 2 : 1;
        for (String k : areas.keySet()) {
            LinearLayout area = areas.get(k);
            area.removeAllViews();
            area.setOrientation(pais ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            List<LinearLayout> colunas = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                LinearLayout c = new LinearLayout(this);
                c.setOrientation(LinearLayout.VERTICAL);
                // Em pé a coluna ocupa a largura toda; deitado divide em duas colunas iguais
                LinearLayout.LayoutParams p = pais
                        ? new LinearLayout.LayoutParams(0, -2, 1f)
                        : new LinearLayout.LayoutParams(-1, -2);
                if (pais) p.setMargins(i == 0 ? 0 : dp(8), 0, i == 0 ? dp(8) : 0, 0);
                area.addView(c, p);
                colunas.add(c);
            }
            List<View> lista = cartoes.get(k);
            for (int i = 0; i < lista.size(); i++) {
                View cartao = lista.get(i);
                if (cartao.getParent() != null) ((ViewGroup) cartao.getParent()).removeView(cartao);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
                p.setMargins(0, 0, 0, dp(14));
                colunas.get(i % n).addView(cartao, p);
            }
        }
    }

    private View montarVeu() {
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(0xCC0A0712);
        f.setClickable(true);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(22), dp(24), dp(22), dp(22));
        c.setBackground(fundoArred(0xF22A1B40, 26, 0x55A855F7));
        c.addView(texto("Conecte o Shizuku", 18, true, TEXTO));
        TextView t = texto("O Edusensi precisa do Shizuku conectado para abrir as abas.", 13, false, SUB);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(8), 0, dp(16));
        c.addView(t);
        c.addView(botao("Conectar ao Shizuku", ROXO_ESCURO, this::pedirPermissao),
                new LinearLayout.LayoutParams(-1, -2));
        f.addView(c, new FrameLayout.LayoutParams(dp(320), -2, Gravity.CENTER));
        return f;
    }

    // ------------------------------------------------------------------
    // Aba Tela
    // ------------------------------------------------------------------

    private void paginaTela() {
        novaPagina("tela", "Tela", "Largura, taxa de atualização, toque e contador.");
        final int[] dpiAlvo = {prefs.getInt("dpi_alvo", 643)};

        LinearLayout sliderDpi = linhaSlider("Valor escolhido", 320, 900, dpiAlvo[0], "",
                v -> dpiAlvo[0] = v);

        confirmaDpi = new LinearLayout(this);
        confirmaDpi.setOrientation(LinearLayout.HORIZONTAL);
        confirmaDpi.setGravity(Gravity.CENTER_VERTICAL);
        confirmaDpi.setPadding(dp(12), dp(10), dp(12), dp(10));
        confirmaDpi.setBackground(fundoArred(0x1AFBBF24, 16, 0x66FBBF24));
        confirmaDpi.setVisibility(View.GONE);
        contagemDpi = texto("", 12, false, AMBAR);
        confirmaDpi.addView(contagemDpi, new LinearLayout.LayoutParams(0, -2, 1f));
        confirmaDpi.addView(botao("Manter", ROXO_ESCURO, this::manterDpi), new LinearLayout.LayoutParams(-2, -2));

        cartoes.get("tela").add(cartao("Largura mínima (DPI)",
                sub("Mesmo número de Opções do desenvolvedor. Número maior deixa tudo menor."),
                sliderDpi,
                linhaBotoes(
                        botao("Aplicar", ROXO_ESCURO, () -> aplicarDpi(dpiAlvo[0])),
                        botao("Restaurar", 0x33FFFFFF, this::restaurarDpi)),
                confirmaDpi));

        // Taxa de atualização
        float[] taxas = getWindowManager().getDefaultDisplay().getSupportedRefreshRates();
        float maxTaxa = 60f;
        boolean tem90 = false;
        for (float t : taxas) {
            if (t > maxTaxa) maxTaxa = t;
            if (Math.abs(t - 90f) < 2f) tem90 = true;
        }
        final float maximo = maxTaxa;
        Button b90 = botao("90 Hz", 0x33FFFFFF, () -> aplicarHz(90f, 90f, "90 Hz"));
        b90.setEnabled(tem90);
        b90.setAlpha(tem90 ? 1f : 0.35f);
        cartoes.get("tela").add(cartao("Taxa de atualização",
                linhaBotoes(
                        botao("60 Hz", 0x33FFFFFF, () -> aplicarHz(60f, 60f, "60 Hz")),
                        b90,
                        botao("120 Hz", 0x33FFFFFF, () -> aplicarHz(120f, 60f, "120 Hz")),
                        botao("Máximo", ROXO_ESCURO, () -> aplicarHz(maximo, maximo, "Máximo"))),
                sub(tem90
                        ? "Máximo usa a maior taxa que o aparelho informa."
                        : "90 Hz não aparece no seu aparelho. Máximo usa a maior taxa que ele informa.")));

        // Toque e animações
        Switch swAnim = novoSwitch(prefs.getBoolean("anim_off", false), v -> {
            prefs.edit().putBoolean("anim_off", v).apply();
            animacoes(v);
        });
        LinearLayout sAtraso = linhaSlider("Atraso do toque longo", 100, 600,
                prefs.getInt("atraso", 300), " ms", v -> {
                    prefs.edit().putInt("atraso", v).apply();
                    rodar("settings put secure long_press_timeout " + v, null);
                });
        LinearLayout sPonteiro = linhaSlider("Velocidade do ponteiro", -7, 7,
                prefs.getInt("ponteiro", 0), "", v -> {
                    prefs.edit().putInt("ponteiro", v).apply();
                    rodar("settings put system pointer_speed " + v, null);
                });
        cartoes.get("tela").add(cartao("Toque e animações",
                linha("Remover animações", "Desliga as animações do sistema", swAnim),
                sAtraso, sPonteiro));

        // Contador de FPS e temperatura (estilo BlueStacks, preto e branco)
        Switch swFps = novoSwitch(prefs.getBoolean("fps_on", true), v -> {
            prefs.edit().putBoolean("fps_on", v).apply();
            atualizarServico();
        });
        Switch swTemp = novoSwitch(prefs.getBoolean("temp_on", false), v -> {
            prefs.edit().putBoolean("temp_on", v).apply();
            atualizarServico();
        });
        LinearLayout sTam = linhaSlider("Tamanho do contador", 10, 24,
                prefs.getInt("fps_tamanho", 16), "", v -> {
                    prefs.edit().putInt("fps_tamanho", v).apply();
                    atualizarServico();
                });
        TextView prev = texto("FPS 60   44°", 13, true, Color.WHITE);
        prev.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        prev.setBackground(fundoArred(0xFF000000, 3, 0));
        prev.setPadding(dp(6), dp(3), dp(6), dp(3));
        LinearLayout blocoPrev = new LinearLayout(this);
        blocoPrev.setPadding(0, dp(12), 0, 0);
        blocoPrev.addView(prev);
        cartoes.get("tela").add(cartao("Contador de FPS e temperatura",
                sub("Estilo antigo do BlueStacks: preto e branco, no canto da tela."),
                linha("Mostrar FPS", null, swFps),
                linha("Mostrar temperatura", "Temperatura do aparelho", swTemp),
                sTam, blocoPrev));
    }

    private void aplicarDpi(int novo) {
        int anterior = prefs.getInt("dpi_atual", 0);
        prefs.edit().putInt("dpi_anterior", anterior).putInt("dpi_atual", novo)
                .putInt("dpi_alvo", novo).apply();
        rodar("wm density " + novo, s -> {
            if (confirmaDpi != null) confirmaDpi.setVisibility(View.VISIBLE);
            segundosDpi = 10;
            contagemDpi.setText("Volta sozinho em 10 s se não confirmar.");
            ui.removeCallbacks(tickDpi);
            ui.postDelayed(tickDpi, 1000);
        });
    }

    private void manterDpi() {
        ui.removeCallbacks(tickDpi);
        if (confirmaDpi != null) confirmaDpi.setVisibility(View.GONE);
        aviso("Largura mantida");
    }

    private void reverterDpi() {
        ui.removeCallbacks(tickDpi);
        int anterior = prefs.getInt("dpi_anterior", 0);
        prefs.edit().putInt("dpi_atual", anterior).apply();
        String cmd = anterior == 0 ? "wm density reset" : "wm density " + anterior;
        rodar(cmd, s -> {
            if (confirmaDpi != null) confirmaDpi.setVisibility(View.GONE);
            aviso("Largura voltou ao valor anterior");
        });
    }

    private void restaurarDpi() {
        ui.removeCallbacks(tickDpi);
        prefs.edit().putInt("dpi_atual", 0).apply();
        rodar("wm density reset", s -> {
            if (confirmaDpi != null) confirmaDpi.setVisibility(View.GONE);
            aviso("Largura restaurada");
        });
    }

    private void aplicarHz(float pico, float minimo, String nome) {
        rodar("settings put system peak_refresh_rate " + pico
                + "; settings put system min_refresh_rate " + minimo,
                s -> aviso("Taxa: " + nome));
    }

    private void animacoes(boolean desligar) {
        String n = desligar ? "0" : "1";
        rodar("settings put global window_animation_scale " + n
                + "; settings put global transition_animation_scale " + n
                + "; settings put global animator_duration_scale " + n, null);
    }

    // Liga ou desliga o serviço do contador, conforme as duas opções
    private void atualizarServico() {
        Intent i = new Intent(this, FpsService.class);
        boolean algum = prefs.getBoolean("fps_on", true) || prefs.getBoolean("temp_on", false);
        if (!algum) {
            stopService(i);
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            aviso("Permita 'Sobrepor a outros apps' para o contador");
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        startForegroundService(i);
    }

    // ------------------------------------------------------------------
    // Aba Desempenho
    // ------------------------------------------------------------------

    private void paginaDesempenho() {
        novaPagina("desempenho", "Desempenho", "Resolução do jogo e ajustes do sistema.");

        // Booster: liga ou desliga todas as opções abaixo
        Switch booster = novoSwitch(prefs.getBoolean("booster", false), v -> {
            prefs.edit().putBoolean("booster", v).apply();
            for (Map.Entry<String, Switch> e : opcoesDesempenho.entrySet()) {
                e.getValue().setChecked(v);
                prefs.edit().putBoolean(e.getKey(), v).apply();
            }
        });
        LinearLayout cardBooster = cartao(null,
                linha("Booster Desempenho",
                        "Liga tudo marcado abaixo que ajuda o desempenho. Desliga e volta ao original.",
                        booster));
        cardBooster.setBackground(fundoArred(0x66A855F7, 22, ROXO));
        cartoes.get("desempenho").add(cardBooster);

        // Resolução do jogo: arrasto em pixels, com três opções
        LinearLayout sRes = linhaSlider("Largura", 480, 1080, resPx, " px", v -> resPx = v);
        Button mAplicar = botao("Aplicar no jogo", 0x33FFFFFF, null);
        Button mAbrir = botao("Somente quando abrir o jogo", 0x33FFFFFF, null);
        Button mOriginal = botao("Deixar original", 0x33FFFFFF, null);
        Button[] modos = {mAplicar, mAbrir, mOriginal};
        String[] chaves = {"aplicar", "abrir", "original"};
        String modoAtual = prefs.getString("res_modo", "abrir");
        for (int i = 0; i < modos.length; i++) {
            final int idx = i;
            modos[i].setOnClickListener(v -> {
                prefs.edit().putString("res_modo", chaves[idx]).apply();
                pintarModos(modos, chaves, chaves[idx]);
            });
        }
        pintarModos(modos, chaves, modoAtual);

        cartoes.get("desempenho").add(cartao("Resolução do jogo",
                sub("Arraste para escolher a largura. Não usa porcentagem."),
                sRes,
                mAplicar, mAbrir, mOriginal,
                linhaBotoes(botao("Salvar escolha", ROXO_ESCURO, this::salvarResolucao))));

        // Opções do jogo
        List<View> jogo = new ArrayList<>();
        jogo.add(opcao("opt_prioridade", "Prioridade do jogo no processador",
                "Dá mais tempo de processador ao jogo aberto"));
        jogo.add(opcao("opt_fps_max", "Manter FPS máximo do aparelho",
                "Tira o limite de FPS do jogo quando o Android permite"));
        jogo.add(opcao("opt_driver", "Driver gráfico por jogo",
                "Só tem efeito se o aparelho tiver driver de jogo instalado"));
        jogo.add(opcao("opt_bateria", "Bateria sem restrição",
                "Evita que o Android limite o jogo em segundo plano"));
        cartoes.get("desempenho").add(cartao("Para o jogo", jogo.toArray(new View[0])));

        // Opções do sistema
        List<View> sistema = new ArrayList<>();
        sistema.add(opcao("opt_modo_bat", "Modo desempenho da bateria",
                "Desliga a economia de energia enquanto estiver ativo"));
        sistema.add(opcao("opt_google", "Reduzir trabalho do Google em segundo plano",
                "Pode atrasar notificações enquanto estiver ligado"));
        sistema.add(opcao("opt_impedir", "Impedir o sistema de fechar o Edusensi",
                "Mantém o contador e a suspensão funcionando com a tela apagada"));
        sistema.add(opcao("opt_fab", "Fechar otimizador do fabricante ao abrir",
                "Para o Game Booster/GOS, se estiver instalado"));
        sistema.add(opcao("opt_espera", "Colocar outros apps em espera ao abrir o jogo",
                "Usa a última lista de apps da aba Limpeza"));
        cartoes.get("desempenho").add(cartao("Sistema", sistema.toArray(new View[0])));

        cartoes.get("desempenho").add(linhaBotoes(botao("Restaurar tudo ao original agora", 0x33FFFFFF,
                this::restaurarTudo)));
    }

    private LinearLayout opcao(String chave, String titulo, String dica) {
        Switch s = novoSwitch(prefs.getBoolean(chave, false),
                v -> prefs.edit().putBoolean(chave, v).apply());
        opcoesDesempenho.put(chave, s);
        return linha(titulo, dica, s);
    }

    private void pintarModos(Button[] bs, String[] chaves, String atual) {
        for (int i = 0; i < bs.length; i++) {
            boolean on = chaves[i].equals(atual);
            bs[i].setBackground(fundoArred(on ? ROXO_ESCURO : 0x33FFFFFF, 16, 0x33FFFFFF));
        }
    }

    private void salvarResolucao() {
        String modo = prefs.getString("res_modo", "abrir");
        prefs.edit().putInt("res_px", resPx).apply();
        if (modo.equals("aplicar")) {
            rodar("wm size " + resPx + "x" + alturaPara(resPx), s -> {
                mostrarSaida(s);
                aviso("Resolução aplicada: " + resPx + " px");
            });
        } else if (modo.equals("original")) {
            rodar("wm size reset", s -> {
                mostrarSaida(s);
                aviso("Resolução voltou ao normal");
            });
        } else {
            aviso("Salvo. Aplicar só ao abrir o jogo ainda não está ligado.");
        }
    }

    private int alturaPara(int px) {
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int w = Math.min(dm.widthPixels, dm.heightPixels);
        int h = Math.max(dm.widthPixels, dm.heightPixels);
        return Math.round(px * (float) h / w);
    }

    private void restaurarTudo() {
        for (Switch s : opcoesDesempenho.values()) s.setChecked(false);
        prefs.edit().putBoolean("booster", false).putInt("res_px", 1080).apply();
        resPx = 1080;
        rodar("wm size reset; wm density reset; settings put global window_animation_scale 1; "
                + "settings put global transition_animation_scale 1; "
                + "settings put global animator_duration_scale 1", s -> {
            mostrarSaida(s);
            aviso("Tudo voltou ao original");
        });
    }

    // ------------------------------------------------------------------
    // Aba Limpeza (processos e apps ficam todos aqui)
    // ------------------------------------------------------------------

    private void paginaLimpeza() {
        novaPagina("limpeza", "Limpeza", "Memória, apps em uso e apps suspensos. Tudo fica nesta aba.");

        ramTexto = texto("Lendo a memória...", 16, true, TEXTO);
        cartoes.get("limpeza").add(cartao("Memória RAM",
                ramTexto,
                linhaBotoes(
                        botao("Atualizar", 0x33FFFFFF, this::atualizarRam),
                        botao("Limpar RAM", ROXO_ESCURO, () ->
                                rodar("am kill-all; pm trim-caches 999G", s -> {
                                    mostrarSaida(s);
                                    atualizarRam();
                                })))));

        LinearLayout listaCard = new LinearLayout(this);
        listaCard.setOrientation(LinearLayout.VERTICAL);
        listaApps = listaCard;

        Button fBotaoUso = botao("Rodando agora", 0x33FFFFFF, () -> trocarFiltro("uso"));
        Button fBotaoTodos = botao("Todos", 0x33FFFFFF, () -> trocarFiltro("todos"));
        Button fBotaoSusp = botao("Suspensos", 0x33FFFFFF, () -> trocarFiltro("susp"));
        botoesFiltro.clear();
        botoesFiltro.put("uso", fBotaoUso);
        botoesFiltro.put("todos", fBotaoTodos);
        botoesFiltro.put("susp", fBotaoSusp);

        escolhaTexto = texto("", 13, true, ROXO_CLARO);
        escolhaTexto.setPadding(0, dp(4), 0, dp(6));

        cartoes.get("limpeza").add(cartao("Apps",
                sub("1. Toque nos apps para escolher (eles ficam com ✓).\n2. Depois toque em Fechar, Suspender ou Reativar."),
                linhaBotoes(fBotaoUso, fBotaoTodos, fBotaoSusp),
                escolhaTexto,
                listaCard,
                linhaBotoes(
                        botao("Marcar todos", 0x33FFFFFF, this::selecionarTodos),
                        botao("Limpar escolha", 0x33FFFFFF, this::limparEscolha)),
                linhaBotoes(
                        botao("Fechar", ROXO_ESCURO, this::fecharSelecionados),
                        botao("Suspender", ROXO_ESCURO, this::suspenderSelecionados)),
                linhaBotoes(
                        botao("Reativar", 0x33FFFFFF, this::reativarSelecionados),
                        botao("Atualizar", 0x33FFFFFF, () -> atualizarApps(true)))));

        cartoes.get("limpeza").add(cartao("Forçar parada",
                sub("Fecha todos os apps de terceiros que estão em uso. O Edusensi e o Shizuku continuam abertos."),
                linhaBotoes(botao("Forçar parada de todos os apps", ROXO_ESCURO, this::forcarTodos))));

        terminal = texto("O resultado aparece aqui.", 12, false, SUB);
        terminal.setTypeface(Typeface.MONOSPACE);
        terminal.setTextColor(0xFFCFC6E2);
        terminal.setBackground(fundoArred(0x99000000, 14, 0x22FFFFFF));
        terminal.setPadding(dp(12), dp(12), dp(12), dp(12));
        cartoes.get("limpeza").add(cartao("Resultado dos comandos", terminal));

        renderApps();
        atualizarRam();
    }

    private void trocarFiltro(String chave) {
        filtroApps = chave;
        renderApps();
    }

    // Destaca o filtro escolhido em roxo
    private void pintarFiltros() {
        for (Map.Entry<String, Button> e : botoesFiltro.entrySet()) {
            boolean on = e.getKey().equals(filtroApps);
            e.getValue().setBackground(on ? fundoBotao(ROXO_ESCURO) : fundoArred(0x33FFFFFF, 16, 0x33FFFFFF));
        }
    }

    private void atualizarRam() {
        fila.execute(() -> {
            String s = executar("cat /proc/meminfo");
            long total = extrairKb(s, "MemTotal");
            long livre = extrairKb(s, "MemAvailable");
            ui.post(() -> {
                if (ramTexto == null) return;
                if (total <= 0) {
                    ramTexto.setText("Não foi possível ler a memória");
                    return;
                }
                double usadoGb = (total - livre) / 1048576.0;
                double totalGb = total / 1048576.0;
                ramTexto.setText(String.format("%.1f GB de %.1f GB em uso", usadoGb, totalGb));
            });
        });
    }

    private long extrairKb(String s, String chave) {
        Matcher m = Pattern.compile(chave + ":\\s+(\\d+)").matcher(s);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    // Lê os apps rodando agora. A lista de apps instalados só é relida ao tocar em Atualizar.
    private void atualizarApps(boolean manual) {
        if (!pronto()) {
            if (manual) aviso("Conecte o Shizuku primeiro");
            return;
        }
        final boolean lerInstalados = manual || todosPacotes.isEmpty();
        fila.execute(() -> {
            List<String> pk = null;
            if (lerInstalados) {
                pk = new ArrayList<>();
                for (String l : executar("pm list packages -3").split("\n")) {
                    if (l.startsWith("package:")) pk.add(l.substring(8).trim());
                }
            }
            Set<String> rodando = new HashSet<>();
            for (String l : executar("ps -A -o NAME").split("\n")) rodando.add(l.trim());
            final List<String> instalados = pk;
            ui.post(() -> {
                if (instalados != null) {
                    todosPacotes.clear();
                    todosPacotes.addAll(instalados);
                }
                emUso.clear();
                for (String p : todosPacotes) {
                    for (String r : rodando) {
                        if (r.equals(p) || r.startsWith(p + ":")) {
                            emUso.add(p);
                            break;
                        }
                    }
                }
                renderApps();
                if (manual) aviso("Lista atualizada: " + todosPacotes.size() + " apps");
            });
        });
    }

    // Nome bonito do app (ex.: "WhatsApp") em vez do nome técnico
    private String nomeDoApp(String pacote) {
        String n = nomesApps.get(pacote);
        if (n == null) {
            try {
                n = getPackageManager().getApplicationLabel(
                        getPackageManager().getApplicationInfo(pacote, 0)).toString();
            } catch (Exception e) {
                n = pacote;
            }
            nomesApps.put(pacote, n);
        }
        return n;
    }

    private List<String> pacotesVisiveis() {
        Set<String> suspensos = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
        List<String> r = new ArrayList<>();
        for (String p : todosPacotes) {
            if (ehProtegido(p)) continue;
            boolean susp = suspensos.contains(p);
            boolean ok;
            if (filtroApps.equals("todos")) ok = true;
            else if (filtroApps.equals("uso")) ok = emUso.contains(p) && !susp;
            else ok = susp;
            if (ok) r.add(p);
        }
        return r;
    }

    // Cada app é uma linha que se marca com um toque: roxo + ✓ quando escolhido
    private void renderApps() {
        pintarFiltros();
        if (listaApps == null) return;
        listaApps.removeAllViews();
        Set<String> suspensos = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
        List<String> visiveis = pacotesVisiveis();
        for (String pkg : visiveis) {
            boolean marcado = selecionados.contains(pkg);
            boolean susp = suspensos.contains(pkg);
            boolean rodando = emUso.contains(pkg);
            String situacao = susp ? "Suspenso" : (rodando ? "Rodando agora" : "Parado");
            int corSituacao = susp ? AMBAR : (rodando ? VERDE : SUB);

            LinearLayout linhaApp = new LinearLayout(this);
            linhaApp.setOrientation(LinearLayout.HORIZONTAL);
            linhaApp.setGravity(Gravity.CENTER_VERTICAL);
            linhaApp.setPadding(dp(14), dp(12), dp(14), dp(12));
            linhaApp.setBackground(fundoArred(marcado ? 0x667C3AED : 0x14FFFFFF, 14,
                    marcado ? ROXO : 0x22FFFFFF));
            linhaApp.setClickable(true);
            linhaApp.setOnClickListener(v -> {
                animarToque(v);
                if (selecionados.contains(pkg)) selecionados.remove(pkg);
                else selecionados.add(pkg);
                renderApps();
            });

            LinearLayout textos = new LinearLayout(this);
            textos.setOrientation(LinearLayout.VERTICAL);
            textos.addView(texto(nomeDoApp(pkg), 15, true, TEXTO));
            textos.addView(texto(situacao, 12, true, corSituacao));
            linhaApp.addView(textos, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView marca = texto(marcado ? "✓" : "○", 20, true, marcado ? LILAS : SUB);
            marca.setGravity(Gravity.CENTER);
            linhaApp.addView(marca, new LinearLayout.LayoutParams(dp(28), -2));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(8));
            listaApps.addView(linhaApp, lp);
        }
        if (visiveis.isEmpty()) {
            listaApps.addView(texto("Nenhum app nesta lista.", 13, false, SUB));
        }
        int n = selecionados.size();
        if (escolhaTexto != null) {
            escolhaTexto.setText(n == 0 ? "Nenhum app escolhido" : n + " app(s) escolhido(s)");
        }
    }

    private void selecionarTodos() {
        List<String> vis = pacotesVisiveis();
        boolean tudo = !vis.isEmpty() && selecionados.containsAll(vis);
        if (tudo) selecionados.removeAll(vis);
        else selecionados.addAll(vis);
        renderApps();
    }

    private void limparEscolha() {
        selecionados.clear();
        renderApps();
    }

    private void fecharSelecionados() {
        List<String> alvo = new ArrayList<>();
        for (String p : selecionados) {
            if (emUso.contains(p) && !ehProtegido(p)) alvo.add(p);
        }
        if (alvo.isEmpty()) {
            aviso("Selecione apps em uso");
            return;
        }
        rodar(comandos("am force-stop", alvo), s -> {
            selecionados.removeAll(alvo);
            mostrarSaida(s);
            atualizarApps(false);
        });
    }

    private void suspenderSelecionados() {
        List<String> alvo = new ArrayList<>();
        for (String p : selecionados) {
            if (!ehProtegido(p)) alvo.add(p);
        }
        if (alvo.isEmpty()) {
            aviso("Selecione apps para suspender");
            return;
        }
        rodar(comandos("pm suspend --user 0", alvo), s -> {
            Set<String> susp = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
            susp.addAll(alvo);
            prefs.edit().putStringSet("susp_ativos", susp).apply();
            mostrarSaida(s);
            renderApps();
        });
    }

    private void reativarSelecionados() {
        List<String> alvo = new ArrayList<>();
        for (String p : selecionados) {
            if (!ehProtegido(p)) alvo.add(p);
        }
        if (alvo.isEmpty()) {
            aviso("Selecione apps para reativar");
            return;
        }
        rodar(comandos("pm unsuspend --user 0", alvo), s -> {
            Set<String> susp = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
            susp.removeAll(alvo);
            prefs.edit().putStringSet("susp_ativos", susp).apply();
            mostrarSaida(s);
            renderApps();
        });
    }

    private void forcarTodos() {
        List<String> alvo = new ArrayList<>();
        for (String p : todosPacotes) {
            if (emUso.contains(p) && !ehProtegido(p)) alvo.add(p);
        }
        if (alvo.isEmpty()) {
            aviso("Nenhum app de terceiros em uso");
            return;
        }
        rodar(comandos("am force-stop", alvo), s -> {
            mostrarSaida(s);
            atualizarApps(false);
        });
    }

    private String comandos(String modelo, Collection<String> pacotes) {
        StringBuilder sb = new StringBuilder();
        for (String p : pacotes) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(modelo).append(' ').append(p);
        }
        return sb.toString();
    }

    private boolean ehProtegido(String p) {
        for (String x : PROTEGIDOS) {
            if (p.equals(x)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Shizuku e comandos
    // ------------------------------------------------------------------

    private boolean pronto() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    private void pedirPermissao() {
        try {
            if (!Shizuku.pingBinder()) aviso("Abra o app Shizuku e toque em Iniciar");
            else if (!pronto()) Shizuku.requestPermission(1);
        } catch (Exception e) {
            aviso("Shizuku indisponível");
        }
        atualizarStatus();
    }

    private void atualizarStatus() {
        ui.post(() -> {
            boolean ok = pronto();
            if (veu != null) veu.setVisibility(ok ? View.GONE : View.VISIBLE);
            if (estado != null) {
                estado.setText(ok ? "● Shizuku\nconectado" : "● Shizuku\nnão conectado");
                estado.setTextColor(ok ? VERDE : AMBAR);
                estado.setBackground(ok
                        ? fundoArred(0x2216A34A, 16, 0x6622C55E)
                        : fundoArred(0x22FBBF24, 16, 0x66FBBF24));
            }
        });
    }

    private void rodar(String cmd, Consumer<String> depois) {
        if (!pronto()) {
            aviso("Conecte o Shizuku primeiro");
            return;
        }
        fila.execute(() -> {
            String saida = executar(cmd);
            if (depois != null) ui.post(() -> depois.accept(saida));
        });
    }

    private void mostrarSaida(String s) {
        if (terminal == null) return;
        terminal.setText(s == null || s.trim().isEmpty() ? "Comando executado." : s.trim());
    }

    private void aviso(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------
    // Peças da interface
    // ------------------------------------------------------------------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private boolean paisagem() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    // Botão principal em degradê roxo; os demais, cinza translúcido
    private Drawable fundoBotao(int cor) {
        if (cor == ROXO_ESCURO || cor == ROXO) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFFB06CFF, 0xFF6D28D9});
            g.setCornerRadius(dp(16));
            g.setStroke(dp(1), 0x66E9D5FF);
            return g;
        }
        return fundoArred(cor, 16, 0x33FFFFFF);
    }

    // Efeito de toque: o elemento encolhe um pouco ao ser apertado e volta ao soltar
    private void animarToque(View v) {
        v.animate().cancel();
        v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).withEndAction(() ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()).start();
    }

    private GradientDrawable fundoArred(int cor, int raio, int borda) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(cor);
        g.setCornerRadius(dp(raio));
        if (borda != 0) g.setStroke(dp(1), borda);
        return g;
    }

    private TextView texto(String s, int sp, boolean negrito, int cor) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(cor);
        if (negrito) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView sub(String s) {
        TextView t = texto(s, 12, false, SUB);
        t.setPadding(0, dp(2), 0, dp(4));
        return t;
    }

    private LinearLayout cartao(String titulo, View... filhos) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        c.setBackground(fundoArred(CARTAO, 22, 0x38A855F7));
        if (titulo != null) {
            TextView t = texto(titulo, 15, true, TEXTO);
            t.setPadding(0, 0, 0, dp(4));
            c.addView(t);
        }
        for (View f : filhos) c.addView(f);
        return c;
    }

    private LinearLayout linha(String titulo, String dica, View controle) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, dp(12), 0, dp(4));
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(texto(titulo, 14, true, TEXTO));
        if (dica != null) t.addView(texto(dica, 11, false, SUB));
        l.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        l.addView(controle);
        return l;
    }

    private Switch novoSwitch(boolean marcado, OnBool ao) {
        Switch s = new Switch(this);
        s.setChecked(marcado);
        s.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        s.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{ROXO, 0x33FFFFFF}));
        s.setOnCheckedChangeListener((b, v) -> ao.mudou(v));
        return s;
    }

    // Barra com valor: o valor aparece ao arrastar e a ação roda quando o dedo solta
    private LinearLayout linhaSlider(String titulo, int min, int max, int atual, String sufixo, OnInt ao) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, dp(12), 0, 0);
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.addView(texto(titulo, 14, true, TEXTO), new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView valor = texto((atual) + sufixo, 15, true, LILAS);
        topo.addView(valor);
        l.addView(topo);
        final int[] atualVal = {atual};
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(atual - min);
        sb.setProgressTintList(ColorStateList.valueOf(ROXO));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(0x22FFFFFF));
        sb.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean doUsuario) {
                atualVal[0] = p + min;
                valor.setText(atualVal[0] + sufixo);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                ao.mudou(atualVal[0]);
            }
        });
        l.addView(sb, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }

    private Button botao(String texto, int cor, Runnable acao) {
        Button b = new Button(this);
        b.setText(texto);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(10), dp(13), dp(10), dp(13));
        // Ondulação ao tocar + leve encolhimento: deixa claro que o botão foi apertado
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), fundoBotao(cor), null));
        b.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).start();
            } else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            }
            return false;
        });
        if (acao != null) b.setOnClickListener(v -> acao.run());
        return b;
    }

    private LinearLayout linhaBotoes(View... bs) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setPadding(0, dp(12), 0, 0);
        for (View b : bs) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(3), 0, dp(3), 0);
            l.addView(b, p);
        }
        return l;
    }

    // Fundo com linhas roxas animadas (leve: cerca de 20 quadros por segundo)
    static class FundoView extends View {
        private final float[][] pts = new float[44][4];
        private final Paint linha = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ponto = new Paint(Paint.ANTI_ALIAS_FLAG);

        final Runnable passo = new Runnable() {
            @Override
            public void run() {
                mover();
                invalidate();
                postDelayed(this, 50);
            }
        };

        FundoView(Context c) {
            super(c);
            Random r = new Random();
            for (float[] p : pts) {
                p[0] = r.nextFloat();
                p[1] = r.nextFloat();
                p[2] = (r.nextFloat() - 0.5f) * 0.004f;
                p[3] = (r.nextFloat() - 0.5f) * 0.004f;
            }
            linha.setStyle(Paint.Style.STROKE);
            linha.setStrokeWidth(1.6f);
            ponto.setStyle(Paint.Style.FILL);
            ponto.setColor(0x8CD8B4FE);
        }

        private void mover() {
            for (float[] p : pts) {
                p[0] += p[2];
                p[1] += p[3];
                if (p[0] < 0 || p[0] > 1) p[2] = -p[2];
                if (p[1] < 0 || p[1] > 1) p[3] = -p[3];
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            postDelayed(passo, 50);
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(passo);
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth();
            float h = getHeight();
            for (int i = 0; i < pts.length; i++) {
                for (int j = i + 1; j < pts.length; j++) {
                    float dx = (pts[i][0] - pts[j][0]) * w;
                    float dy = (pts[i][1] - pts[j][1]) * h;
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    if (d < 170) {
                        linha.setColor(Color.argb((int) (90 * (1 - d / 170f)), 168, 85, 247));
                        c.drawLine(pts[i][0] * w, pts[i][1] * h, pts[j][0] * w, pts[j][1] * h, linha);
                    }
                }
            }
            for (float[] p : pts) c.drawCircle(p[0] * w, p[1] * h, 2.2f, ponto);
        }
    }

    // ------------------------------------------------------------------
    // Funções usadas pelo FpsService e pelo LimpezaService (não mexer)
    // ------------------------------------------------------------------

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

    // Abre um processo que fica rodando (usado pelo contador de FPS)
    static Process abrirProcesso(String script) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess",
                String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, new String[]{"sh", "-c", script}, null, null);
    }

    // Bateria "Sem restrição" no jogo; volta ao otimizado ao fechar o app ou desligar
    static String comandoBateria(String pacote, boolean ligar) {
        String modo = ligar ? "allow" : "default";
        return "cmd appops set " + pacote + " RUN_ANY_IN_BACKGROUND " + modo
                + "; cmd appops set " + pacote + " RUN_IN_BACKGROUND " + modo
                + "; dumpsys deviceidle whitelist " + (ligar ? "+" : "-") + pacote + "; ";
    }

    // Preferência do driver gráfico por app: 0 padrão, 1 driver de jogo, 2 driver do sistema.
    static String driverAplicar(String pacote, int modo) {
        String[] chaves = {"game_driver_opt_in_apps", "game_driver_prerelease_opt_in_apps",
                "game_driver_opt_out_apps"};
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < chaves.length; i++) {
            String atual = executar("settings get global " + chaves[i]).trim();
            List<String> lista = new ArrayList<>();
            if (!atual.isEmpty() && !atual.equals("null") && !atual.startsWith("Erro")) {
                for (String p : atual.split(",")) {
                    if (!p.isEmpty() && !p.equals(pacote)) lista.add(p);
                }
            }
            int destino = modo == 1 ? 0 : (modo == 2 ? 2 : -1);
            if (i == destino) lista.add(pacote);
            String novo = android.text.TextUtils.join(",", lista);
            log.append(executar(novo.isEmpty() ? "settings delete global " + chaves[i]
                    : "settings put global " + chaves[i] + " " + novo));
        }
        return log.toString();
    }
}
