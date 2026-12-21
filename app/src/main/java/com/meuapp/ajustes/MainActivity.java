package com.meuapp.ajustes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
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
import android.view.ViewGroup;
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
    private LinearLayout processosLista;
    private final List<String> procPacotes = new ArrayList<>();
    private boolean[] procMarcados = new boolean[0];
    private static final String[] BOOSTERS = {
            "com.samsung.android.game.gamehome", "com.samsung.android.game.gametools",
            "com.samsung.android.game.gos", "com.miui.gamebooster",
            "com.coloros.gamespaceui", "com.oneplus.gamespace", "com.motorola.gamemode"
    };
    static final int DESTAQUE = 0xFFFF1A1A; // cor do app (vermelho forte)
    static final int FUNDO = 0xFF0F0F14, CARTAO = 0xFF1C1C26, BOTAO = 0xFF2D2D3D;

    private LinearLayout raiz, listaJogos;
    private View telaConfig;      // configurações antigas (abas)
    private boolean naConfig;     // true quando as configurações estão abertas
    private TextView status, log, larguraAtual;
    private Button conectar;
    private final List<Button> botoesDown = new ArrayList<>();
    private SeekBar barraLargura;
    private TextView novoValor;
    private int alvoLargura = 630;
    private int ultimaOrientacao = -1;
    private boolean largTocada = false;
    private final Map<String, String> ligarCmds = new HashMap<>();
    private final Map<String, java.util.function.Supplier<String>> ligarGeradores = new HashMap<>();
    private final List<Button> botoesHz = new ArrayList<>();
    private SharedPreferences prefs;

    private final Shizuku.OnBinderReceivedListener ligou = this::aoConectar;
    private final Shizuku.OnBinderDeadListener caiu = this::atualizarStatus;
    private final Shizuku.OnRequestPermissionResultListener resposta = (c, r) -> atualizarStatus();

    private void aoConectar() {
        atualizarStatus();
        // Se o app foi fechado sem passar pelo "X" dos recentes (forçar parada, recompilar),
        // o celular ficou com ajustes do app. Devolve ao padrão antes de reaplicar o que está ligado.
        new Thread(() -> {
            if (prefs.getBoolean("sujo", false)) {
                String cmd = LimpezaService.restaurar(this, prefs, false);
                if (!cmd.isEmpty()) executar(cmd);
                prefs.edit().putBoolean("sujo", false).apply();
            }
            restaurarEstadoSalvo();
        }).start();
    }

    // Reaplica, toda vez que o Shizuku conecta (abrir o app de novo), qualquer opção que você
    // deixou ligada da última vez. Sem isso, o switch ficava marcado na tela mas o celular já
    // tinha voltado ao padrão sozinho (o LimpezaService desfaz tudo quando o app é fechado).
    private void restaurarEstadoSalvo() {
        // Roda numa thread própria (NÃO usa a fila principal). Se o Shizuku demorar ou travar
        // nesse comando, isso não pode impedir o resto do app (suspender apps, limpar cache etc.)
        // de funcionar, já que tudo mais usa a mesma fila única.
        new Thread(() -> {
            StringBuilder cmd = new StringBuilder();
            for (Map.Entry<String, String> e : ligarCmds.entrySet()) {
                if (prefs.getBoolean("opt_" + e.getKey(), false)) {
                    cmd.append(e.getValue()).append("; ");
                }
            }
            for (Map.Entry<String, java.util.function.Supplier<String>> e : ligarGeradores.entrySet()) {
                if (prefs.getBoolean("opt_" + e.getKey(), false)) {
                    cmd.append(e.getValue().get()).append("; ");
                }
            }
            if (cmd.length() > 0) {
                prefs.edit().putBoolean("sujo", true).apply();
                executar(cmd.toString());
            }
        }).start();
    }

    // Fundo preto com rede de linhas e pontos vermelhos, desenhada no código (sem imagem).
    static class FundoRede extends android.view.View {
        private static final int N = 34;
        private final android.graphics.Paint linha = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint ponto = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final float[] px = new float[N];
        private final float[] py = new float[N];

        FundoRede(android.content.Context c) {
            super(c);
            setBackgroundColor(FUNDO);
            java.util.Random r = new java.util.Random(2024);
            for (int i = 0; i < N; i++) {
                px[i] = r.nextFloat();
                py[i] = r.nextFloat();
            }
            linha.setStyle(android.graphics.Paint.Style.STROKE);
            linha.setStrokeWidth(1.2f);
            linha.setColor(0xFFFF1A1A);
            ponto.setStyle(android.graphics.Paint.Style.FILL);
            ponto.setColor(0xFFFF1A1A);
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c);
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            float dist = Math.min(w, h) * 0.36f;
            for (int i = 0; i < N; i++) {
                for (int j = i + 1; j < N; j++) {
                    float dx = (px[i] - px[j]) * w, dy = (py[i] - py[j]) * h;
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    if (d < dist) {
                        linha.setAlpha((int) (255 * (1f - d / dist) * 0.32f));
                        c.drawLine(px[i] * w, py[i] * h, px[j] * w, py[j] * h, linha);
                    }
                }
            }
            for (int i = 0; i < N; i++) {
                ponto.setAlpha(i % 4 == 0 ? 140 : 90);
                c.drawCircle(px[i] * w, py[i] * h, (i % 4 == 0) ? 3.2f : 2f, ponto);
            }
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("config", MODE_PRIVATE);
        startService(new Intent(this, LimpezaService.class));

        // Em paisagem: coluna da esquerda (logo, status e abas) + coluna da direita (conteúdo).
        // Em retrato: tudo empilhado, como antes.
        ultimaOrientacao = getResources().getConfiguration().orientation;
        boolean paisagem = ultimaOrientacao == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout base = new LinearLayout(this);
        base.setOrientation(paisagem ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        base.setFitsSystemWindows(true);
        base.setPadding(32, 24, 32, 0);
        android.widget.FrameLayout raizFundo = new android.widget.FrameLayout(this);
        raizFundo.addView(new FundoRede(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        raizFundo.addView(base, new android.widget.FrameLayout.LayoutParams(-1, -1));
        telaConfig = raizFundo;
        mostrarInicio();

        LinearLayout colEsq = new LinearLayout(this);
        colEsq.setOrientation(LinearLayout.VERTICAL);
        LinearLayout colDir = new LinearLayout(this);
        colDir.setOrientation(LinearLayout.VERTICAL);
        if (paisagem) {
            base.addView(colEsq, new LinearLayout.LayoutParams(0, -1, 0.38f));
            base.addView(colDir, new LinearLayout.LayoutParams(0, -1, 0.62f));
            colDir.setPadding(24, 0, 0, 0);
            raiz = colEsq;
        } else {
            raiz = base;
        }
        LinearLayout marca = linha();
        marca.setGravity(Gravity.CENTER_VERTICAL);
        marca.setPadding(6, 8, 6, 0);
        raiz.addView(marca);
        // Logo: quadradinho com gradiente vermelho e a letra E, ao lado do nome
        TextView logoE = new TextView(this);
        logoE.setText("E");
        logoE.setTextSize(22);
        logoE.setTypeface(Typeface.DEFAULT_BOLD);
        logoE.setTextColor(Color.WHITE);
        logoE.setGravity(Gravity.CENTER);
        GradientDrawable gLogo = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFFF3B3B, 0xFFB00020});
        gLogo.setCornerRadius(16);
        logoE.setBackground(gLogo);
        LinearLayout.LayoutParams plogo = new LinearLayout.LayoutParams(56, 56);
        plogo.rightMargin = 14;
        marca.addView(logoE, plogo);
        TextView nome1 = new TextView(this);
        nome1.setText("EDUSENSI");
        nome1.setTextSize(27);
        nome1.setTypeface(Typeface.DEFAULT_BOLD);
        nome1.setTextColor(Color.WHITE);
        nome1.setLetterSpacing(0.08f);
        TextView nome2 = new TextView(this);
        nome2.setText("PRO");
        nome2.setTextSize(15);
        nome2.setTypeface(Typeface.DEFAULT_BOLD);
        nome2.setTextColor(Color.WHITE);
        nome2.setLetterSpacing(0.15f);
        nome2.setPadding(22, 8, 22, 8);
        pintar(nome2, DESTAQUE);
        LinearLayout.LayoutParams pn = new LinearLayout.LayoutParams(-2, -2);
        pn.leftMargin = 20;
        marca.addView(nome1);
        marca.addView(nome2, pn);
        TextView sub = texto("OTIMIZADOR PARA JOGOS", 11);
        sub.setTextColor(0xFF8A8A99);
        sub.setLetterSpacing(0.2f);
        status = texto("", 13);
        status.setGravity(Gravity.CENTER);
        status.setPadding(24, 14, 24, 14);
        pintar(status, CARTAO);
        LinearLayout.LayoutParams ps = new LinearLayout.LayoutParams(-1, -2);
        ps.setMargins(6, 12, 6, 8);
        status.setLayoutParams(ps);
        conectar = criarBotao("Conectar ao Shizuku", this::pedirPermissao);
        pintar(conectar, DESTAQUE);
        raiz.addView(conectar);

        LinearLayout abas = linha();
        if (paisagem) {
            // Em paisagem as abas ficam uma embaixo da outra, na coluna da esquerda
            abas.setOrientation(LinearLayout.VERTICAL);
            colEsq.addView(abas, new LinearLayout.LayoutParams(-1, -2));
        } else {
            HorizontalScrollView abasScroll = new HorizontalScrollView(this);
            abasScroll.setHorizontalScrollBarEnabled(false);
            abasScroll.addView(abas);
            base.addView(abasScroll);
        }
        ScrollView scroll = new ScrollView(this);
        if (paisagem) {
            colDir.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        } else {
            base.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        LinearLayout paginas = new LinearLayout(this);
        paginas.setOrientation(LinearLayout.VERTICAL);
        paginas.setPadding(0, 0, 0, 80);
        scroll.addView(paginas);

        String[] nomes = {"Tela", "Desempenho", "Processos", "Limpeza"};
        LinearLayout[] pagina = new LinearLayout[nomes.length];
        Button[] aba = new Button[nomes.length];
        float densidadeAba = getResources().getDisplayMetrics().density;
        for (int i = 0; i < nomes.length; i++) {
            final int n = i;
            pagina[i] = new LinearLayout(this);
            pagina[i].setOrientation(LinearLayout.VERTICAL);
            paginas.addView(pagina[i]);
            aba[i] = criarBotao(nomes[i], () -> {
                for (int k = 0; k < nomes.length; k++) {
                    pagina[k].setVisibility(k == n ? View.VISIBLE : View.GONE);
                    pintar(aba[k], k == n ? DESTAQUE : BOTAO);
                }
                scroll.scrollTo(0, 0);
            });
            aba[i].setTextSize(13);
            aba[i].setTypeface(Typeface.DEFAULT_BOLD);
            int padAba = (int) (18 * densidadeAba);
            aba[i].setPadding(padAba, 0, padAba, 0);
            if (paisagem) {
                LinearLayout.LayoutParams pAba = new LinearLayout.LayoutParams(-1, -2);
                pAba.bottomMargin = (int) (8 * densidadeAba);
                abas.addView(aba[i], pAba);
            } else {
                abas.addView(aba[i], new LinearLayout.LayoutParams(-2, -2));
            }
        }

        cartao(pagina[0], "Largura mínima");
        TextView subL = texto("Mesmo número de Opções do desenvolvedor", 12);
        subL.setTextColor(0xFF8A8A99);
        // Linha compacta: atual → novo (no lugar dos dois blocos grandes)
        LinearLayout pares = linha();
        pares.setGravity(Gravity.CENTER_VERTICAL);
        raiz.addView(pares);
        larguraAtual = new TextView(this);
        novoValor = new TextView(this);
        larguraAtual.setTextSize(18);
        novoValor.setTextSize(18);
        larguraAtual.setTextColor(DESTAQUE);
        novoValor.setTextColor(Color.WHITE);
        larguraAtual.setTypeface(null, android.graphics.Typeface.BOLD);
        novoValor.setTypeface(null, android.graphics.Typeface.BOLD);
        TextView seta = new TextView(this);
        seta.setText("  →  ");
        seta.setTextSize(16);
        seta.setTextColor(0xFF8A8A99);
        pares.addView(larguraAtual);
        pares.addView(seta);
        pares.addView(novoValor);

        LinearLayout passo = linha();
        passo.setGravity(Gravity.CENTER_VERTICAL);
        raiz.addView(passo);
        barraLargura = new SeekBar(this);
        barraLargura.setMax(900 - 320);
        barraLargura.setProgress(alvoLargura - 320);
        barraLargura.setProgressTintList(ColorStateList.valueOf(DESTAQUE));
        barraLargura.setThumbTintList(ColorStateList.valueOf(DESTAQUE));
        barraLargura.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar x, int pr, boolean usuario) {
                alvoLargura = pr + 320;
                novoValor.setText(String.valueOf(alvoLargura));
                if (usuario) largTocada = true;
            }
            public void onStartTrackingTouch(SeekBar x) {}
            public void onStopTrackingTouch(SeekBar x) {}
        });
        novoValor.setText(String.valueOf(alvoLargura));
        Button menos = criarBotao("−", () -> {});
        Button mais = criarBotao("+", () -> {});
        repetirAoSegurar(menos, () -> {
            largTocada = true;
            barraLargura.setProgress(barraLargura.getProgress() - 1);
        });
        repetirAoSegurar(mais, () -> {
            largTocada = true;
            barraLargura.setProgress(barraLargura.getProgress() + 1);
        });
        menos.setTextSize(20);
        mais.setTextSize(20);
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(130, -2);
        pb.setMargins(6, 8, 6, 8);
        passo.addView(menos, pb);
        passo.addView(barraLargura, new LinearLayout.LayoutParams(0, -2, 1));
        passo.addView(mais, pb);
        controles.add(menos);
        controles.add(mais);

        grade(new String[]{"500", "600", "630", "700"}, new int[]{500, 600, 630, 700}, v -> {
            largTocada = true;
            barraLargura.setProgress(v - 320);
        });
        LinearLayout acoes = linha();
        raiz.addView(acoes);
        Button aplicar = criarBotao("Aplicar", () -> aplicarLargura(alvoLargura));
        aplicar.setTypeface(Typeface.DEFAULT_BOLD);
        pintar(aplicar, DESTAQUE);
        Button voltarLargura = criarBotao("Restaurar", this::restaurarLargura);
        for (Button bt : new Button[]{aplicar, voltarLargura}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMargins(6, 8, 6, 8);
            acoes.addView(bt, p);
            controles.add(bt);
        }
        TextView rod = texto("Número maior deixa tudo menor. Se ficar ruim, volta sozinho em 10 s.", 12);
        rod.setTextColor(0xFF8A8A99);

        cartao(pagina[0], "Taxa de atualização");
        LinearLayout seg = linha();
        pintar(seg, FUNDO);
        seg.setPadding(8, 8, 8, 8);
        LinearLayout.LayoutParams ls = new LinearLayout.LayoutParams(-1, -2);
        ls.setMargins(6, 12, 6, 8);
        raiz.addView(seg, ls);
        String[] nh = {"60 Hz", "90 Hz", "120 Hz", "Máximo"};
        int[] vh = {60, 90, 120, 999};
        for (int i = 0; i < nh.length; i++) {
            final int hzv = vh[i];
            Button bh = criarBotao(nh[i], () -> forcarHz(hzv));
            bh.setTextSize(13);
            bh.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams lh = new LinearLayout.LayoutParams(0, -2, 1);
            lh.setMargins(4, 4, 4, 4);
            seg.addView(bh, lh);
            botoesHz.add(bh);
            if ((hzv == 90 || hzv == 120) && !aceitaTaxa(hzv)) {
                bh.setEnabled(false);
                bh.setAlpha(0.35f);
            } else {
                controles.add(bh);
            }
        }
        marcarHz();
        TextView infoHz = texto("Seu celular aceita: " + taxasDaTela() + ". 60 = padrão. 120 = adaptável (sobe e desce). Máximo = trava no mais alto.", 12);
        infoHz.setTextColor(0xFF8A8A99);

        cartao(pagina[0], "Atraso do manter pressionado");
        grade(new String[]{"0,3 s", "0,5 s"}, new int[]{300, 500}, this::atraso);
        grade(new String[]{"1 s", "1,5 s"}, new int[]{1000, 1500}, this::atraso);
        texto("Personalizar", 14);
        barra(200, 1500, 300, " ms", this::atraso);

        cartao(pagina[0], "Velocidade do ponteiro");
        barra(-7, 7, 0, "", v -> rodar("settings put system pointer_speed " + v));

        // Mouse Pro, Meus jogos e Contador de FPS ficam só no menu principal e no menu flutuante
        listaJogos = new LinearLayout(this);
        listaJogos.setOrientation(LinearLayout.VERTICAL);

        cartao(pagina[1], "Resolução do jogo (gráficos)");
        TextView avisoDown = texto("Deixa só a imagem do jogo mais pixelada ao abrir por aqui (Jogar ou Turbo). Não mexe em DPI, largura mínima nem na tela.", 12);
        avisoDown.setTextColor(0xFF8A8A99);
        LinearLayout segD = linha();
        pintar(segD, FUNDO);
        segD.setPadding(8, 8, 8, 8);
        LinearLayout.LayoutParams lsd = new LinearLayout.LayoutParams(-1, -2);
        lsd.setMargins(6, 12, 6, 8);
        raiz.addView(segD, lsd);
        int[] vd = {100, 80, 70, 60, 50, 40, 30};
        for (int i = 0; i < vd.length; i++) {
            final int pct = vd[i];
            Button bd = criarBotao(pct == 100 ? "Normal" : pct + "%", () -> escolherDown(pct));
            bd.setTextSize(11);
            bd.setPadding(0, 0, 0, 0);
            bd.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams ld = new LinearLayout.LayoutParams(0, -2, 1);
            ld.setMargins(2, 4, 2, 4);
            segD.addView(bd, ld);
            botoesDown.add(bd);
            controles.add(bd);
        }
        marcarDown();

        cartao(pagina[1], "Desempenho");
        TextView d1 = texto("Ligue o que quiser. Cada opção pode ser desligada depois.", 12);
        d1.setTextColor(0xFF8A8A99);
        opcaoContador("Contador de FPS", "Mostra os quadros por segundo do jogo no canto da tela.", "fps_on", true);
        opcaoContador("Contador de temperatura", "Mostra a temperatura do processador ao lado do FPS, no mesmo estilo. Se o FPS estiver desligado, aparece só a temperatura.", "temp_on", false);
        opcao("Reduzir animações de tela", "Desliga as animações do sistema.", "anim",
                "settings put global window_animation_scale 0.0; settings put global transition_animation_scale 0.0; settings put global animator_duration_scale 0.0",
                "settings put global window_animation_scale 1.0; settings put global transition_animation_scale 1.0; settings put global animator_duration_scale 1.0");
        opcao("Modo desempenho", "Desliga economia de energia e bateria adaptável.", "energia",
                "settings put global low_power 0; settings put global adaptive_battery_management_enabled 0; settings put system psm_switch 0",
                "settings put global adaptive_battery_management_enabled 1");
        opcao("Limitar processos em segundo plano", "Deixa no máximo 2 processos de apps rodando em segundo plano. Libera CPU e RAM pro jogo. Ao desligar, volta ao padrão do Android.", "limite_bg",
                "settings put global background_process_limit 2",
                "settings delete global background_process_limit");
        opcao("Reduzir trabalho do Google em segundo plano", "Impede os serviços do Google de rodarem sem você abrir apps. Pode atrasar notificações e sincronização enquanto estiver ligado.", "gms_bg",
                "cmd appops set com.google.android.gms RUN_ANY_IN_BACKGROUND ignore",
                "cmd appops set com.google.android.gms RUN_ANY_IN_BACKGROUND allow");
        botao("Driver gráfico por jogo", this::escolherJogoDriver);
        TextView dDrv = texto("Prioridade de driver para o jogo escolhido. Só tem efeito se o aparelho tiver driver de jogo instalado. Use Turbo depois para reabrir o jogo.", 12);
        dDrv.setTextColor(0xFF8A8A99);
        if (Build.VERSION.SDK_INT >= 31) {
            opcao("Parar o congelamento de apps em cache (App Freezer)", "Recurso do Android 12+ que pode deixar o jogo com soluço ao voltar de outro app.", "freezer",
                    "settings put global cached_apps_freezer disabled",
                    "settings delete global cached_apps_freezer");
        }
        opcaoDinamica("Tirar os jogos da economia de bateria (Doze)",
                "Impede o Android de colocar os jogos escolhidos pra dormir em segundo plano. Funciona em qualquer marca e no Android 11 a 16.",
                "doze_jogos",
                () -> {
                    StringBuilder c = new StringBuilder();
                    for (String p : jogos()) c.append("dumpsys deviceidle whitelist +").append(p).append("; ");
                    return c.length() > 0 ? c.toString() : "echo sem_jogos_escolhidos";
                },
                () -> {
                    StringBuilder c = new StringBuilder();
                    for (String p : jogos()) c.append("dumpsys deviceidle whitelist -").append(p).append("; ");
                    return c.length() > 0 ? c.toString() : "echo sem_jogos_escolhidos";
                });
        String fabricante = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        String marcaCelular = Build.BRAND == null ? "" : Build.BRAND.toLowerCase(Locale.ROOT);
        boolean fechaMuitoApp = fabricante.contains("xiaomi") || marcaCelular.contains("xiaomi")
                || marcaCelular.contains("redmi") || marcaCelular.contains("poco");
        opcao("Impedir o sistema de fechar o Edusensi em segundo plano",
                fechaMuitoApp
                        ? "O MIUI/HyperOS costuma matar apps em segundo plano com mais força que outras marcas; isso mantém o contador de FPS e a suspensão de apps funcionando mesmo com a tela apagada."
                        : "Mantém o contador de FPS e a suspensão de apps funcionando mesmo com a tela apagada. Funciona em qualquer marca e no Android 11 a 16.",
                "miui_vivo",
                "dumpsys deviceidle whitelist +" + getPackageName(),
                "dumpsys deviceidle whitelist -" + getPackageName());
        interruptorSimples("Fechar o otimizador de jogos do fabricante ao abrir", "Para o Game Booster/GOS da Samsung, Xiaomi, Realme ou Motorola antes de abrir o jogo pelo Turbo, se estiver instalado.", "boosterkill");
        interruptorSimples("Colocar outros apps abertos em espera ao abrir o jogo", "Usa a última lista lida em Processos. Abra a aba Processos uma vez para isso funcionar.", "espera_outros");
        TextView d2 = texto("Bateria sem restrição fica no menu de cada jogo (toque no jogo).", 12);
        d2.setTextColor(0xFF8A8A99);
        botao("Restaurar tudo ao original agora", this::restaurarTudoAgora);
        TextView d3 = texto("Ao fechar o Edusensi (tirar dos recentes), tudo isso volta ao original sozinho.", 12);
        d3.setTextColor(0xFF8A8A99);


        cartao(pagina[2], "Processos (CPU e RAM)");
        TextView pInfo = texto("Mostra os apps que mais usam processador e RAM agora. Fechar aqui é igual a fechar pelo botão Recentes; suspender impede o app de rodar até você fechar o Edusensi.", 12);
        pInfo.setTextColor(0xFF8A8A99);
        botao("Atualizar lista", this::atualizarProcessos);
        processosLista = new LinearLayout(this);
        processosLista.setOrientation(LinearLayout.VERTICAL);
        raiz.addView(processosLista);
        botao("Fechar selecionados agora", () -> acaoProcessos(false));
        botao("Suspender selecionados", () -> acaoProcessos(true));
        TextView pInfo2 = texto("Suspender volta ao normal sozinho quando você fecha o Edusensi.", 12);
        pInfo2.setTextColor(0xFF8A8A99);
        botao("Limpar RAM do sistema", () -> rodarComRam("pm trim-caches 999G; am kill-all", "Limpeza de RAM"));

        cartao(pagina[3], "Limpeza de memória");
        texto("Para os apps em segundo plano que ocupam memória RAM.", 12);
        botao("Limpar memória RAM", () -> rodarComRam("pm trim-caches 999G; am kill-all", "Limpeza de RAM"));
        cartao(pagina[3], "Forçar parada");
        texto("Fecha todos os apps de terceiros. O Edusensi e o Shizuku continuam abertos.", 12);
        botao("Forçar parada de todos os apps", () -> rodar(
                "for p in $(pm list packages -3 | cut -d: -f2 | grep -v -e com.meuapp.ajustes -e moe.shizuku -e me.piebridge.brevent); do am force-stop $p; done; echo Apps parados"));
        cartao(pagina[3], "Apps suspensos");
        texto("Suspenso fica cinza, não abre e não usa memória até você reativar.", 12);
        botao("Escolher apps para suspender", this::escolherSuspensos);
        botao("Reativar apps", this::reativarApps);

        cartao(pagina[1], "Compilar jogos");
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

    @Override
    protected void onResume() {
        super.onResume();
        atualizarStatus();
    }

    // O manifesto avisa o app do giro sem recriar a tela; aqui a gente recria só quando a
    // orientação muda de verdade, pra montar o layout de retrato ou de paisagem.
    @Override
    public void onConfigurationChanged(Configuration novo) {
        super.onConfigurationChanged(novo);
        if (novo.orientation != ultimaOrientacao) {
            recreate();
        }
    }

    @Override
    protected void onDestroy() {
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
        status.setText(ok ? "●  Shizuku conectado" : "●  Shizuku desconectado (app bloqueado)");
        status.setTextColor(ok ? 0xFF4ADE80 : 0xFFF87171);
        conectar.setVisibility(ok ? View.GONE : View.VISIBLE);
        for (View v : controles) v.setEnabled(ok);
        if (ok) {
            lerLargura();
            if (!prefs.getBoolean("limpou_v25", false)) {
                prefs.edit().putBoolean("limpou_v25", true).apply();
                fila.execute(() -> executar("setprop debug.graphics.game_default_frame_rate.disabled false"));
            }
            if (!prefs.getBoolean("limpou_v24", false)) {
                final boolean estavaScan = prefs.getBoolean("opt_scan", false);
                prefs.edit().putBoolean("limpou_v24", true).putBoolean("opt_blur", false)
                        .putBoolean("opt_logativ", false).putBoolean("opt_looper", false)
                        .putBoolean("opt_scan", false).apply();
                fila.execute(() -> executar("settings put global disable_window_blurs 0; "
                        + "settings put global activity_starts_logging_enabled 1; "
                        + "cmd looper_stats enable; " + (estavaScan ? LimpezaService.SCAN_VOLTA : "")));
            }
            if (!prefs.getBoolean("limpou_v23", false)) {
                prefs.edit().putBoolean("limpou_v23", true).apply();
                fila.execute(() -> executar("cmd power set-fixed-performance-mode-enabled false"));
            }
            if (!prefs.getBoolean("limpou_v18", false)) {
                prefs.edit().putBoolean("limpou_v18", true).apply();
                fila.execute(() -> executar("setprop debug.hwui.renderer ''; setprop debug.sf.hw 0; "
                        + "settings put global disable_window_blurs 0; cmd thermalservice reset"));
            }
        }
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

    // Abre um processo que fica rodando (usado pelo contador de FPS)
    static Process abrirProcesso(String script) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess",
                String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, new String[]{"sh", "-c", script}, null, null);
    }

    // Mede quanta RAM estava livre antes e depois de um comando, para mostrar o que liberou
    private long memDisponivelKb() {
        String saida = executar("cat /proc/meminfo | grep MemAvailable");
        Matcher m = Pattern.compile("(\\d+)").matcher(saida);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    private void rodarComRam(String cmd, String tituloAcao) {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        fila.execute(() -> {
            long antes = memDisponivelKb();
            String saida = executar(cmd);
            try {
                Thread.sleep(800);
            } catch (InterruptedException ignorado) {
            }
            long depois = memDisponivelKb();
            String resumo;
            if (antes >= 0 && depois >= 0) {
                long liberadoMb = Math.max(0, (depois - antes) / 1024);
                resumo = tituloAcao + ": liberou aproximadamente " + liberadoMb + " MB de RAM";
            } else {
                resumo = tituloAcao + " feito.";
            }
            final String saidaFinal = saida, resumoFinal = resumo;
            tela.post(() -> {
                log.setText("> " + cmd + "\n" + (saidaFinal.isEmpty() ? "OK" : saidaFinal) + "\n" + resumoFinal);
                aviso(resumoFinal);
            });
        });
    }

    private void rodar(String cmd) {
        if (!pronto()) {
            atualizarStatus();
            aviso("Ative o Shizuku primeiro");
            return;
        }
        prefs.edit().putBoolean("sujo", true).apply();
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

    // Largura mínima (dp) = menor lado da tela em pixels * 160 / densidade
    private int menorLado(String saida) {
        int[] t = ler(saida, "Override", "(\\d+)x(\\d+)");
        if (t == null) t = ler(saida, "Physical", "(\\d+)x(\\d+)");
        return t == null ? 0 : Math.min(t[0], t[1]);
    }

    // Lê a largura mínima real que o sistema está usando (igual às Opções do desenvolvedor)
    private int swAtual() {
        Matcher m = Pattern.compile("sw(\\d+)dp").matcher(executar("am get-config"));
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private void lerLargura() {
        if (!pronto()) return;
        fila.execute(() -> {
            int sw = swAtual();
            if (sw == 0) {
                String s = executar("wm size; wm density");
                int[] d = ler(s, "Override", "(\\d+)(?!\\d|x)");
                if (d == null) d = ler(s, "Physical", "(\\d+)(?!\\d|x)");
                int lado = menorLado(s);
                if (d == null || lado == 0) return;
                sw = lado * 160 / d[0];
            }
            final int valor = sw;
            tela.post(() -> {
                larguraAtual.setText(String.valueOf(valor));
                if (!largTocada && valor >= 320 && valor <= 900) {
                    barraLargura.setProgress(valor - 320);
                }
            });
        });
    }

    private void aplicarLargura(int dp) {
        if (!pronto()) return;
        if (dp < 320 || dp > 900) {
            aviso("Use um valor entre 320 e 900");
            return;
        }
        fila.execute(() -> {
            String s = executar("wm size; wm density");
            int lado = menorLado(s);
            if (lado == 0) {
                tela.post(() -> log.setText(s));
                return;
            }
            int[] antes = ler(s, "Override", "(\\d+)(?!\\d|x)");
            String voltar = antes == null ? "wm density reset" : "wm density " + antes[0];
            // guarda o valor que o celular tinha antes da primeira mudança
            if (!prefs.contains("dpi_original")) {
                prefs.edit().putString("dpi_original", voltar).apply();
            }
            // aplica e confere o valor real; ajusta até bater com o pedido
            int dens = lado * 160 / dp;
            for (int t = 0; t < 4; t++) {
                executar("wm density " + dens);
                int sw = swAtual();
                if (sw == 0 || sw == dp) break;
                int novo = Math.round(dens * (float) sw / dp);
                if (novo == dens) break;
                dens = novo;
            }
            executar("wm density " + dens);
            final int usado = dens;
            tela.post(() -> {
                log.setText("Densidade usada: " + usado);
                lerLargura();
                perguntarManter(voltar);
            });
        });
    }

    private void restaurarLargura() {
        String original = prefs.getString("dpi_original", null);
        if (original == null) {
            aviso("O app ainda não mudou a largura");
            return;
        }
        rodar(original);
        prefs.edit().remove("dpi_original").apply();
        lerLargura();
    }

    // Se não confirmar em 10 segundos, volta sozinho
    private void perguntarManter(String voltar) {
        final boolean[] decidido = {false};
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Manter esta configuração?")
                .setMessage("Volta sozinho em 10 segundos.")
                .setCancelable(false)
                .setPositiveButton("Manter", (x, y) -> decidido[0] = true)
                .setNegativeButton("Voltar", (x, y) -> {
                    decidido[0] = true;
                    rodar(voltar);
                    lerLargura();
                })
                .show();
        tela.postDelayed(() -> {
            if (!decidido[0]) {
                rodar(voltar);
                lerLargura();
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

    // Carrega os ícones uma vez só (fora da tela, em thread separada) para não travar a lista
    private Map<String, Drawable> carregarIcones(List<String> pacotes) {
        PackageManager pm = getPackageManager();
        Map<String, Drawable> m = new HashMap<>();
        for (String p : pacotes) {
            try {
                m.put(p, pm.getApplicationIcon(p));
            } catch (Exception ignorado) {
            }
        }
        return m;
    }

    // Lista com ícone de cada app, para os diálogos de escolher jogo e suspender apps.
    // Reaproveita as views (convertView) e usa ícones já carregados, para não travar ao clicar.
    private BaseAdapter adaptadorApps(List<String> pacotes, Map<String, String> nomes,
                                       Map<String, String> subtitulos, Map<String, Drawable> icones,
                                       boolean[] marcados) {
        float densidade = getResources().getDisplayMetrics().density;
        return new BaseAdapter() {
            public int getCount() {
                return pacotes.size();
            }

            public Object getItem(int i) {
                return pacotes.get(i);
            }

            public long getItemId(int i) {
                return i;
            }

            public View getView(int pos, View conv, ViewGroup pai) {
                LinearLayout l;
                ImageView icone;
                LinearLayout textos;
                TextView t, sub;
                CheckBox cx;
                if (conv instanceof LinearLayout) {
                    l = (LinearLayout) conv;
                    icone = (ImageView) l.getChildAt(0);
                    textos = (LinearLayout) l.getChildAt(1);
                    t = (TextView) textos.getChildAt(0);
                    sub = (TextView) textos.getChildAt(1);
                    cx = l.getChildCount() > 2 ? (CheckBox) l.getChildAt(2) : null;
                } else {
                    l = new LinearLayout(MainActivity.this);
                    l.setOrientation(LinearLayout.HORIZONTAL);
                    l.setGravity(Gravity.CENTER_VERTICAL);
                    l.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                    int pad = (int) (16 * densidade);
                    l.setPadding(pad, pad, pad, pad);
                    icone = new ImageView(MainActivity.this);
                    int tam = (int) (40 * densidade);
                    icone.setLayoutParams(new LinearLayout.LayoutParams(tam, tam));
                    l.addView(icone);
                    textos = new LinearLayout(MainActivity.this);
                    textos.setOrientation(LinearLayout.VERTICAL);
                    t = new TextView(MainActivity.this);
                    t.setTextColor(Color.WHITE);
                    t.setTextSize(15);
                    sub = new TextView(MainActivity.this);
                    sub.setTextColor(0xFF8A8A99);
                    sub.setTextSize(12);
                    textos.addView(t);
                    textos.addView(sub);
                    LinearLayout.LayoutParams lt = new LinearLayout.LayoutParams(0, -2, 1);
                    lt.setMarginStart((int) (16 * densidade));
                    l.addView(textos, lt);
                    if (marcados != null) {
                        cx = new CheckBox(MainActivity.this);
                        cx.setClickable(false);
                        cx.setFocusable(false);
                        cx.setButtonTintList(ColorStateList.valueOf(Color.WHITE));
                        l.addView(cx);
                    } else {
                        cx = null;
                    }
                }
                String pacote = pacotes.get(pos);
                icone.setImageDrawable(icones.get(pacote));
                t.setText(nomes.get(pacote));
                String subTexto = subtitulos == null ? null : subtitulos.get(pacote);
                sub.setVisibility(subTexto == null ? View.GONE : View.VISIBLE);
                if (subTexto != null) sub.setText(subTexto);
                if (cx != null) cx.setChecked(marcados[pos]);
                return l;
            }
        };
    }

    private void escolherApp() {
        aviso("Carregando apps...");
        fila.execute(() -> {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            TreeMap<String, String> nomePorPacote = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (ResolveInfo r : getPackageManager().queryIntentActivities(i, 0)) {
                String pacote = r.activityInfo.packageName;
                if (!pacote.equals(getPackageName())) {
                    nomePorPacote.put(r.loadLabel(getPackageManager()) + "\n" + pacote, pacote);
                }
            }
            List<String> pacotes = new ArrayList<>(nomePorPacote.values());
            Map<String, String> nomes = new HashMap<>();
            for (String chave : nomePorPacote.keySet()) nomes.put(nomePorPacote.get(chave), chave.split("\n")[0]);
            Map<String, Drawable> icones = carregarIcones(pacotes);
            tela.post(() -> new AlertDialog.Builder(this)
                    .setTitle("Escolha o jogo")
                    .setAdapter(adaptadorApps(pacotes, nomes, null, icones, null), (d, n) -> {
                        Set<String> s = jogos();
                        s.add(pacotes.get(n));
                        prefs.edit().putStringSet("jogos", s).apply();
                        mostrarJogos();
                        if (!naConfig) mostrarInicio(); // atualiza a grade da tela inicial na hora
                    })
                    .show());
        });
    }

    private void mostrarJogos() {
        listaJogos.removeAllViews();
        PackageManager pm = getPackageManager();
        float densidade = getResources().getDisplayMetrics().density;
        for (String pacote : jogos()) {
            LinearLayout linha = linha();
            linha.setGravity(Gravity.CENTER_VERTICAL);
            int pad = (int) (8 * densidade);
            linha.setPadding(0, pad, 0, pad);
            ImageView icone = new ImageView(this);
            int tam = (int) (32 * densidade);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(tam, tam);
            lp.setMarginEnd((int) (12 * densidade));
            icone.setLayoutParams(lp);
            try {
                icone.setImageDrawable(pm.getApplicationIcon(pacote));
            } catch (Exception ignorado) {
            }
            linha.addView(icone);
            Button b = criarBotao(nome(pacote), () -> menuJogo(pacote));
            linha.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
            listaJogos.addView(linha);
        }
    }

    // Abre o jogo, liga o contador de FPS e mostra a janela flutuante do Mouse Pro
    // Jogar: abre o jogo normal, sem mapeador e sem menu. Só o contador (se estiver ligado em Desempenho).
    private void jogarNormal(String pacote, boolean turbo) {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        jogar(pacote, turbo);
        iniciarContador();
    }

    // Liga o contador de FPS/temperatura, se alguma das opções estiver ligada em Desempenho
    private void iniciarContador() {
        if (!FpsService.algumAtivo(prefs) || FpsService.ligado) return;
        if (Settings.canDrawOverlays(this)) {
            startForegroundService(new Intent(this, FpsService.class));
        } else {
            aviso("Contador sem permissão: ative 'Sobrepor a outros apps' para o Edusensi.");
        }
    }

    // ---------- Tela inicial deitada (estilo MSI App Player) ----------

    private void mostrarInicio() {
        naConfig = false;
        setContentView(montarInicio());
    }

    private void abrirConfig() {
        naConfig = true;
        setContentView(telaConfig);
    }

    @Override
    public void onBackPressed() {
        if (naConfig) mostrarInicio();
        else super.onBackPressed();
    }

    // Grade só com os ícones dos jogos, um "+" para adicionar e a engrenagem para as configurações
    private View montarInicio() {
        float dens = getResources().getDisplayMetrics().density;
        android.widget.FrameLayout raizI = new android.widget.FrameLayout(this);
        raizI.addView(new FundoRede(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int) (28 * dens), (int) (16 * dens), (int) (28 * dens), 0);
        raizI.addView(col, new android.widget.FrameLayout.LayoutParams(-1, -1));

        LinearLayout topo = linha();
        topo.setGravity(Gravity.CENTER_VERTICAL);
        TextView titulo = new TextView(this);
        titulo.setText("EDUSENSI PRO");
        titulo.setTextSize(18);
        titulo.setTypeface(Typeface.DEFAULT_BOLD);
        titulo.setTextColor(Color.WHITE);
        topo.addView(titulo, new LinearLayout.LayoutParams(0, -2, 1));
        TextView engrenagem = new TextView(this);
        engrenagem.setText("⚙");
        engrenagem.setTextSize(28);
        engrenagem.setTextColor(Color.WHITE);
        engrenagem.setPadding((int) (12 * dens), 0, (int) (12 * dens), 0);
        engrenagem.setOnClickListener(v -> abrirConfig());
        topo.addView(engrenagem);
        col.addView(topo, new LinearLayout.LayoutParams(-1, -2));

        ScrollView rolagem = new ScrollView(this);
        LinearLayout grade = new LinearLayout(this);
        grade.setOrientation(LinearLayout.VERTICAL);
        grade.setPadding(0, (int) (16 * dens), 0, (int) (16 * dens));
        rolagem.addView(grade);
        col.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1));

        // Quantas colunas cabem na largura da tela
        int lado = (int) (96 * dens), margem = (int) (6 * dens);
        int largura = getResources().getDisplayMetrics().widthPixels;
        int colunas = Math.max(3, (largura - (int) (56 * dens)) / (lado + 2 * margem));

        String[] pacotes = jogos().toArray(new String[0]);
        int total = pacotes.length + 1; // +1 é o botão de adicionar
        LinearLayout linhaAtual = null;
        for (int i = 0; i < total; i++) {
            if (i % colunas == 0) {
                linhaAtual = linha();
                grade.addView(linhaAtual);
            }
            View t = i < pacotes.length ? tileJogo(pacotes[i]) : tileMais();
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(lado, lado);
            lp.setMargins(margem, margem, margem, margem);
            linhaAtual.addView(t, lp);
        }
        return raizI;
    }

    private View tileJogo(String pacote) {
        float dens = getResources().getDisplayMetrics().density;
        android.widget.FrameLayout t = new android.widget.FrameLayout(this);
        GradientDrawable fundo = new GradientDrawable();
        fundo.setColor(0xFF1B1B26);
        fundo.setCornerRadius(20 * dens);
        t.setBackground(fundo);
        ImageView icone = new ImageView(this);
        int pad = (int) (12 * dens);
        icone.setPadding(pad, pad, pad, pad);
        try {
            icone.setImageDrawable(getPackageManager().getApplicationIcon(pacote));
        } catch (Exception ignorado) {
        }
        t.addView(icone, new android.widget.FrameLayout.LayoutParams(-1, -1));
        t.setOnClickListener(v -> menuJogoInicio(pacote));
        t.setOnLongClickListener(v -> {
            removerJogo(pacote);
            return true;
        });
        return t;
    }

    private View tileMais() {
        float dens = getResources().getDisplayMetrics().density;
        android.widget.FrameLayout t = new android.widget.FrameLayout(this);
        GradientDrawable fundo = new GradientDrawable();
        fundo.setColor(0xFF1B1B26);
        fundo.setCornerRadius(20 * dens);
        t.setBackground(fundo);
        TextView mais = new TextView(this);
        mais.setText("+");
        mais.setTextSize(40);
        mais.setTextColor(0xFFFF1A1A);
        mais.setGravity(Gravity.CENTER);
        t.addView(mais, new android.widget.FrameLayout.LayoutParams(-1, -1));
        t.setOnClickListener(v -> escolherApp());
        return t;
    }

    // Ao tocar no jogo: só duas opções
    private void menuJogoInicio(String pacote) {
        float dens = getResources().getDisplayMetrics().density;
        LinearLayout caixa = new LinearLayout(this);
        caixa.setOrientation(LinearLayout.VERTICAL);
        caixa.setPadding((int) (20 * dens), (int) (16 * dens), (int) (20 * dens), (int) (16 * dens));
        TextView t = new TextView(this);
        t.setText(nome(pacote));
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        caixa.addView(t, new LinearLayout.LayoutParams(-1, -2));
        final AlertDialog[] dlg = new AlertDialog[1];
        Button jogarB = criarBotao("JOGAR", () -> {
            dlg[0].dismiss();
            jogarNormal(pacote, false);
        });
        Button turbo = criarBotao("TURBINAR E JOGAR", () -> {
            dlg[0].dismiss();
            jogar(pacote, true);
            iniciarContador();
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-1, -2);
        lp1.topMargin = (int) (12 * dens);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-1, -2);
        lp2.topMargin = (int) (12 * dens);
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(-1, -2);
        lp3.topMargin = (int) (12 * dens);
        caixa.addView(jogarB, lp1);
        caixa.addView(turbo, lp3);
        dlg[0] = new AlertDialog.Builder(this).setView(caixa).create();
        dlg[0].show();
    }

    // Ajustes do jogo escolhido: porcentagem da resolução e FPS máximo. Valem toda vez que você toca em Jogar.
    private void ajustesDoJogo(String pacote) {
        float dens = getResources().getDisplayMetrics().density;
        LinearLayout caixa = new LinearLayout(this);
        caixa.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * dens);
        caixa.setPadding(pad, pad, pad, pad);
        String atual = prefs.getString("down_" + pacote, "");
        int pctAtual = atual.isEmpty() ? 100 : Math.round(Float.parseFloat(atual) * 100);

        TextView rotulo = new TextView(this);
        rotulo.setTextColor(Color.WHITE);
        rotulo.setTextSize(16);
        rotulo.setText("Resolução: " + pctAtual + "%");
        caixa.addView(rotulo);

        // Barra de 30% a 100%
        SeekBar barra = new SeekBar(this);
        barra.setMax(70);
        barra.setProgress(pctAtual - 30);
        barra.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progresso, boolean doUsuario) {
                rotulo.setText("Resolução: " + (progresso + 30) + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });
        caixa.addView(barra, new LinearLayout.LayoutParams(-1, -2));

        Switch fps = new Switch(this);
        fps.setText("FPS máximo para este jogo");
        fps.setTextColor(Color.WHITE);
        fps.setChecked(prefs.getBoolean("fpsmax_" + pacote, false));
        LinearLayout.LayoutParams lf = new LinearLayout.LayoutParams(-1, -2);
        lf.topMargin = (int) (16 * dens);
        caixa.addView(fps, lf);

        AlertDialog[] dlg = new AlertDialog[1];
        Button salvar = criarBotao("SALVAR", () -> {
            int pct = barra.getProgress() + 30;
            SharedPreferences.Editor e = prefs.edit();
            if (pct >= 100) e.remove("down_" + pacote);
            else e.putString("down_" + pacote, String.format(Locale.US, "%.2f", pct / 100f));
            e.putBoolean("fpsmax_" + pacote, fps.isChecked()).apply();
            dlg[0].dismiss();
            aviso("Salvo. Vale na próxima vez que você tocar em Jogar.");
        });
        LinearLayout.LayoutParams ls = new LinearLayout.LayoutParams(-1, -2);
        ls.topMargin = (int) (16 * dens);
        caixa.addView(salvar, ls);

        dlg[0] = new AlertDialog.Builder(this).setTitle(nome(pacote)).setView(caixa).create();
        dlg[0].show();
    }

    // Segurar o ícone remove o jogo da lista (com confirmação)
    private void removerJogo(String pacote) {
        new AlertDialog.Builder(this)
                .setMessage("Remover " + nome(pacote) + " da lista?")
                .setPositiveButton("Remover", (d, w) -> {
                    Set<String> s = jogos();
                    s.remove(pacote);
                    prefs.edit().putStringSet("jogos", s).apply();
                    mostrarInicio();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void menuJogo(String pacote) {
        String[] opcoes = {"Jogar", "Turbinar e jogar", "Ajustes de resolução e FPS", "Remover da lista"};
        new AlertDialog.Builder(this)
                .setTitle(nome(pacote))
                .setItems(opcoes, (d, n) -> {
                    if (n == 0) jogarNormal(pacote, false);
                    if (n == 1) jogar(pacote, true);
                    if (n == 2) ajustesDoJogo(pacote);
                    if (n == 3) {
                        Set<String> s = jogos();
                        s.remove(pacote);
                        prefs.edit().putStringSet("jogos", s).apply();
                        mostrarJogos();
                    }
                })
                .show();
    }

    // Bateria "Sem restrição" no jogo; volta ao otimizado ao fechar o app ou desligar
    static String comandoBateria(String pacote, boolean ligar) {
        String modo = ligar ? "allow" : "default";
        return "cmd appops set " + pacote + " RUN_ANY_IN_BACKGROUND " + modo
                + "; cmd appops set " + pacote + " RUN_IN_BACKGROUND " + modo
                + "; dumpsys deviceidle whitelist " + (ligar ? "+" : "-") + pacote + "; ";
    }

    private void marcarBateria(String pacote, boolean ativo) {
        Set<String> ativos = new HashSet<>(prefs.getStringSet("bat_ativos", new HashSet<>()));
        if (ativo) ativos.add(pacote); else ativos.remove(pacote);
        prefs.edit().putStringSet("bat_ativos", ativos).apply();
    }

    // Preferência do driver gráfico por app: 0 padrão, 1 driver de jogo, 2 driver do sistema.
    // Roda comandos direto (chamar fora da tela principal).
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

    private void escolherJogoDriver() {
        List<String> lista = new ArrayList<>(jogos());
        if (lista.isEmpty()) {
            aviso("Adicione um jogo em Meus jogos primeiro");
            return;
        }
        String[] nomes = new String[lista.size()];
        for (int i = 0; i < nomes.length; i++) nomes[i] = nome(lista.get(i));
        new AlertDialog.Builder(this).setTitle("Escolha o jogo")
                .setItems(nomes, (d, n) -> escolherDriver(lista.get(n))).show();
    }

    private void escolherDriver(String pacote) {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        int atual = prefs.getInt("drv_" + pacote, 0);
        String[] op = {"Padrão", "Driver de jogo (mais prioridade)", "Driver do sistema"};
        op[atual] = op[atual] + "  \u2713";
        new AlertDialog.Builder(this).setTitle("Driver gráfico: " + nome(pacote))
                .setItems(op, (d, n) -> fila.execute(() -> {
                    String saida = driverAplicar(pacote, n);
                    Set<String> ativos = new HashSet<>(prefs.getStringSet("drv_ativos", new HashSet<>()));
                    if (n == 0) ativos.remove(pacote); else ativos.add(pacote);
                    prefs.edit().putInt("drv_" + pacote, n).putStringSet("drv_ativos", ativos).apply();
                    tela.post(() -> {
                        log.setText("Driver de " + nome(pacote) + ": " + op[n] + "\n" + saida);
                        aviso("Aplicado. Reabra o jogo (Turbo) para valer.");
                    });
                })).show();
    }

    private void restaurarTudoAgora() {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        for (Switch sw : opcoes) sw.setChecked(false);
        rodar(LimpezaService.restaurar(this, prefs, false));
        marcarHz();
        marcarDown();
    }

    // Reduz a imagem só desse app, sem mexer na tela do celular.
    // Ordem importa: o Android refaz os ajustes do jogo quando o modo muda, então a
    // compatibilidade é ligada por último, depois de uma pausa.
    // Resolução e FPS do jogo pelo formato oficial do Android (game_overlay, modo 2 = desempenho).
    // Doc: developer.android.com/games/optimize/adpf/gamemode/gamemode-interventions
    // fator vazio = sem redução; fps 0 = sem limite. O jogo precisa reiniciar para valer.
    private String comandoDownscale(String pacote, String fator, int fps) {
        StringBuilder cfg = new StringBuilder("mode=2");
        if (!fator.isEmpty()) cfg.append(",downscaleFactor=").append(fator);
        if (fps > 0) cfg.append(",fps=").append(fps);
        return "device_config put game_overlay " + pacote + " " + cfg + "; "
                + "echo ---; device_config get game_overlay " + pacote + "; ";
    }

    private String taxasDaTela() {
        TreeSet<Integer> taxas = new TreeSet<>();
        for (Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes()) {
            taxas.add(Math.round(m.getRefreshRate()));
        }
        return taxas + " Hz";
    }

    private int taxaMaxima() {
        int max = 60;
        for (Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes()) {
            max = Math.max(max, Math.round(m.getRefreshRate()));
        }
        return max;
    }

    private boolean aceitaTaxa(int hz) {
        for (Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes()) {
            if (Math.abs(Math.round(m.getRefreshRate()) - hz) <= 2) return true;
        }
        return false;
    }

    // 60 = padrão do celular, 90 = só se existir, 120 = adaptável, 999 = máximo (trava no mais alto)
    private String comandoHz(int hz) {
        String modo = "settings put secure refresh_rate_mode ";
        String pico = "settings put system peak_refresh_rate ";
        String minimo = "settings put system min_refresh_rate ";
        if (hz == 999) {
            int max = taxaMaxima();
            return modo + "2; " + pico + max + ".0; " + minimo + max + ".0; ";
        }
        if (hz == 120) return modo + "1; " + pico + "120.0; " + minimo + "60.0; ";
        if (hz == 90) return modo + "1; " + pico + "90.0; " + minimo + "90.0; ";
        // padrão: também limpa valores que sobraram de testes antigos
        return modo + "0; settings delete system peak_refresh_rate; settings delete system min_refresh_rate; ";
    }

    // Guarda o modo original do aparelho antes da primeira mudança
    private void guardarModoOriginal() {
        if (!prefs.contains("modo_original")) {
            prefs.edit().putString("modo_original",
                    executar("settings get secure refresh_rate_mode").trim()).apply();
        }
    }

    private void marcarHz() {
        int atual = prefs.getInt("hz", -1);
        int[] valores = {60, 90, 120, 999};
        for (int i = 0; i < botoesHz.size(); i++) {
            pintar(botoesHz.get(i), valores[i] == atual ? DESTAQUE : 0x00000000);
        }
    }

    private void forcarHz(int hz) {
        if (!pronto()) return;
        prefs.edit().putInt("hz", hz).apply();
        marcarHz();
        fila.execute(() -> {
            guardarModoOriginal();
            String saida = executar(comandoHz(hz)
                    + "echo modo: $(settings get secure refresh_rate_mode)"
                    + " min: $(settings get system min_refresh_rate)"
                    + " pico: $(settings get system peak_refresh_rate)");
            tela.post(() -> log.setText(saida));
        });
    }

    private void restaurarHz() {
        String original = prefs.getString("modo_original", "");
        String modo = original.matches("\\d+")
                ? "settings put secure refresh_rate_mode " + original + "; " : "";
        prefs.edit().putInt("hz", 0).remove("modo_original").apply();
        marcarHz();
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

    // Apps do sistema que pesam bastante e valem suspender, mesmo marcados como "sistema"
    private static final Set<String> SISTEMA_PERMITIDO = new HashSet<>(Arrays.asList(
            "com.android.vending", "com.android.chrome", "com.google.android.youtube",
            // Google
            "com.google.android.gm",                       // Gmail (e-mail)
            "com.google.android.apps.messaging",           // Google Mensagens
            "com.google.android.apps.maps",                // Google Maps (localização no mapa)
            "com.google.android.apps.photos",              // Google Fotos
            "com.google.android.GoogleCamera",             // Câmera do Google
            "com.google.android.googlequicksearchbox",     // App do Google
            "com.google.android.apps.docs",                // Google Drive
            "com.google.android.apps.youtube.music",       // YouTube Music
            // Samsung
            "com.samsung.android.messaging",               // Mensagens Samsung
            "com.samsung.android.email.provider",          // E-mail Samsung
            "com.sec.android.app.camera",                  // Câmera Samsung
            "com.sec.android.gallery3d",                   // Galeria Samsung
            "com.samsung.android.app.spage"));

    private void escolherSuspensos() {
        abrirSeletorApps(false);
    }

    private void reativarApps() {
        abrirSeletorApps(true);
    }

    // Abre a lista de apps (para suspender) ou dos apps suspensos (para reativar). A lista carrega em outra thread,
    // para não esperar a fila de comandos do Shizuku.
    private void abrirSeletorApps(boolean reativar) {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        aviso("Carregando apps...");
        new Thread(() -> {
            try {
                List<String> pacotes = new ArrayList<>();
                Map<String, String> nomes = new HashMap<>();
                if (reativar) {
                    List<String> suspensos = new ArrayList<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
                    java.util.Collections.sort(suspensos);
                    for (String p : suspensos) {
                        pacotes.add(p);
                        nomes.put(p, rotuloApp(p));
                    }
                } else {
                    String teclado = Settings.Secure.getString(getContentResolver(),
                            Settings.Secure.DEFAULT_INPUT_METHOD);
                    Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                    TreeMap<String, String> porNome = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                    for (ResolveInfo r : getPackageManager().queryIntentActivities(i, 0)) {
                        String pacote = r.activityInfo.packageName;
                        boolean sistema = (r.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                        if ((sistema && !SISTEMA_PERMITIDO.contains(pacote)) || pacote.equals(getPackageName())
                                || pacote.equals("moe.shizuku.privileged.api")
                                || (teclado != null && teclado.startsWith(pacote + "/"))
                                || jogos().contains(pacote)) {
                            continue;
                        }
                        porNome.put(r.loadLabel(getPackageManager()) + "\n" + pacote, pacote);
                    }
                    for (String chave : porNome.keySet()) {
                        String p = porNome.get(chave);
                        pacotes.add(p);
                        nomes.put(p, chave.split("\n")[0]);
                    }
                }
                Map<String, Drawable> icones = carregarIcones(pacotes);
                tela.post(() -> mostrarSeletorApps(pacotes, nomes, icones, reativar));
            } catch (Exception e) {
                tela.post(() -> aviso("Não consegui carregar a lista: " + e.getMessage()));
            }
        }).start();
    }

    private void mostrarSeletorApps(List<String> pacotes, Map<String, String> nomes,
                                    Map<String, Drawable> icones, boolean reativar) {
        if (pacotes.isEmpty()) {
            aviso(reativar ? "Nenhum app suspenso." : "Nenhum app para listar.");
            return;
        }
        boolean[] marcados = new boolean[pacotes.size()];
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        ListView lv = new ListView(this);
        BaseAdapter ad = adaptadorApps(pacotes, nomes, null, icones, marcados);
        lv.setAdapter(ad);
        lv.setOnItemClickListener((pai, v, pos, id) -> {
            marcados[pos] = !marcados[pos];
            ad.notifyDataSetChanged();
        });
        col.addView(lv, new LinearLayout.LayoutParams(-1, (int) (dp * 360)));

        Button todos = new Button(this);
        todos.setText("Selecionar todos");
        todos.setAllCaps(false);
        todos.setOnClickListener(v -> {
            boolean tudo = true;
            for (boolean m : marcados) if (!m) tudo = false;
            for (int n = 0; n < marcados.length; n++) marcados[n] = !tudo;
            ad.notifyDataSetChanged();
            todos.setText(tudo ? "Selecionar todos" : "Desmarcar todos");
        });
        col.addView(todos, new LinearLayout.LayoutParams(-1, -2));

        AlertDialog[] dlg = new AlertDialog[1];
        Button acao = new Button(this);
        acao.setText(reativar ? "Reativar selecionados" : "Suspender selecionados");
        acao.setAllCaps(false);
        acao.setOnClickListener(v -> {
            Set<String> escolhidos = marcadosDe(pacotes, marcados);
            dlg[0].dismiss();
            if (reativar) reativarPacotes(escolhidos);
            else suspenderPacotes(escolhidos);
        });
        col.addView(acao, new LinearLayout.LayoutParams(-1, -2));

        dlg[0] = new AlertDialog.Builder(this)
                .setTitle(reativar ? "Reativar apps" : "Suspender apps")
                .setView(col)
                .setNegativeButton("Fechar", null)
                .create();
        dlg[0].show();
    }

    private Set<String> marcadosDe(List<String> pacotes, boolean[] marcados) {
        Set<String> s = new HashSet<>();
        for (int n = 0; n < pacotes.size(); n++) {
            if (marcados[n]) s.add(pacotes.get(n));
        }
        return s;
    }

    private String rotuloApp(String pacote) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pacote, 0)).toString();
        } catch (Exception e) {
            return pacote;
        }
    }

    // Suspende e fecha os apps escolhidos. O resultado aparece em "Resultado dos comandos".
    private void suspenderPacotes(Set<String> pacs) {
        if (pacs.isEmpty()) {
            aviso("Marque pelo menos um app.");
            return;
        }
        StringBuilder cmd = new StringBuilder();
        for (String p : pacs) {
            cmd.append("(am force-stop ").append(p).append("; pm suspend --user 0 ").append(p).append(") ; ");
        }
        Set<String> ativos = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
        ativos.addAll(pacs);
        prefs.edit().putStringSet("susp_ativos", ativos).apply();
        rodarComRam(cmd.toString(), "Suspensos");
    }

    // Reativa os apps escolhidos e tira da lista de suspensos.
    private void reativarPacotes(Set<String> pacs) {
        if (pacs.isEmpty()) {
            aviso("Marque pelo menos um app.");
            return;
        }
        StringBuilder cmd = new StringBuilder();
        for (String p : pacs) {
            cmd.append("(pm unsuspend --user 0 ").append(p).append(") ; ");
        }
        Set<String> ativos = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
        ativos.removeAll(pacs);
        prefs.edit().putStringSet("susp_ativos", ativos).apply();
        rodarComRam(cmd.toString(), "Reativados");
    }

    private void atualizarProcessos() {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        aviso("Lendo uso do processador e RAM...");
        fila.execute(() -> {
            String cpuTxt = executar("dumpsys cpuinfo");
            String memTxt = executar("dumpsys meminfo");
            Map<String, Double> cpu = new HashMap<>();
            Matcher mc = Pattern.compile("([\\d.]+)%\\s+\\d+/(\\S+):\\s").matcher(cpuTxt);
            while (mc.find()) {
                String pac = mc.group(2).split(":")[0];
                try {
                    cpu.merge(pac, Double.parseDouble(mc.group(1)), Math::max);
                } catch (NumberFormatException ignorado) {
                }
            }
            Map<String, Long> ram = new HashMap<>();
            Matcher mm = Pattern.compile("([\\d,]+)K:\\s+(\\S+)\\s+\\(pid").matcher(memTxt);
            while (mm.find()) {
                String pac = mm.group(2).split(":")[0];
                try {
                    ram.merge(pac, Long.parseLong(mm.group(1).replace(",", "")), Long::sum);
                } catch (NumberFormatException ignorado) {
                }
            }
            Set<String> todos = new HashSet<>();
            todos.addAll(cpu.keySet());
            todos.addAll(ram.keySet());
            PackageManager pm = getPackageManager();
            String teclado = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            List<String> validos = new ArrayList<>();
            for (String pac : todos) {
                if (pac.equals(getPackageName())
                        || (teclado != null && teclado.startsWith(pac + "/"))) {
                    continue;
                }
                try {
                    ApplicationInfo ai = pm.getApplicationInfo(pac, 0);
                    boolean sistema = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    if (sistema && !SISTEMA_PERMITIDO.contains(pac)) continue;
                } catch (Exception e) {
                    continue; // não é um app instalado (processo do sistema)
                }
                validos.add(pac);
            }
            validos.sort((a, b) -> Long.compare(ram.getOrDefault(b, 0L), ram.getOrDefault(a, 0L)));
            List<String> top = validos.size() > 20 ? new ArrayList<>(validos.subList(0, 20)) : validos;
            Map<String, String> nomes = new HashMap<>();
            Map<String, String> subs = new HashMap<>();
            for (String pac : top) {
                nomes.put(pac, nome(pac));
                double c = cpu.getOrDefault(pac, 0.0);
                long r = ram.getOrDefault(pac, 0L);
                subs.put(pac, String.format(Locale.US, "CPU %.0f%%  \u2022  RAM %d MB", c, r / 1024));
            }
            Map<String, Long> ramTop = new HashMap<>();
            for (String pac : top) ramTop.put(pac, ram.getOrDefault(pac, 0L));
            Map<String, Drawable> icones = carregarIcones(top);
            tela.post(() -> montarProcessos(top, nomes, subs, ramTop, icones));
        });
    }

    private void montarProcessos(List<String> pacotes, Map<String, String> nomes, Map<String, String> subs,
                                  Map<String, Long> ramKb, Map<String, Drawable> icones) {
        procPacotes.clear();
        procPacotes.addAll(pacotes);
        procMarcados = new boolean[pacotes.size()];
        processosLista.removeAllViews();
        if (pacotes.isEmpty()) {
            TextView vazio = new TextView(this);
            vazio.setText("Nenhum app pesado encontrado agora.");
            vazio.setTextSize(13);
            vazio.setTextColor(Color.WHITE);
            vazio.setPadding(0, 8, 0, 8);
            processosLista.addView(vazio);
            return;
        }
        float densidade = getResources().getDisplayMetrics().density;
        long maiorRam = 0;
        for (long v : ramKb.values()) if (v > maiorRam) maiorRam = v;
        for (int idx = 0; idx < pacotes.size(); idx++) {
            int pos = idx;
            String pac = pacotes.get(idx);
            LinearLayout linhaApp = linha();
            linhaApp.setGravity(Gravity.CENTER_VERTICAL);
            int pad = (int) (8 * densidade);
            linhaApp.setPadding(0, pad, 0, pad);
            ImageView icone = new ImageView(this);
            int tam = (int) (32 * densidade);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(tam, tam);
            lp.setMarginEnd((int) (12 * densidade));
            icone.setLayoutParams(lp);
            icone.setImageDrawable(icones.get(pac));
            linhaApp.addView(icone);
            LinearLayout textos = new LinearLayout(this);
            textos.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText(nomes.get(pac));
            t.setTextSize(14);
            t.setTextColor(Color.WHITE);
            TextView sub = new TextView(this);
            sub.setText(subs.get(pac));
            sub.setTextSize(12);
            sub.setTextColor(0xFF8A8A99);
            textos.addView(t);
            textos.addView(sub);
            long usoRam = ramKb.getOrDefault(pac, 0L);
            if (maiorRam > 0) {
                LinearLayout barra = new LinearLayout(this);
                int alturaBarra = Math.max(1, (int) (4 * densidade));
                LinearLayout.LayoutParams lpBarra = new LinearLayout.LayoutParams(-1, alturaBarra);
                lpBarra.topMargin = (int) (4 * densidade);
                barra.setLayoutParams(lpBarra);
                View cheia = new View(this);
                cheia.setBackgroundColor(DESTAQUE);
                View vazia = new View(this);
                vazia.setBackgroundColor(0xFF2D2D3D);
                long resto = Math.max(0, maiorRam - usoRam);
                barra.addView(cheia, new LinearLayout.LayoutParams(0, -1, Math.max(1, usoRam)));
                if (resto > 0) barra.addView(vazia, new LinearLayout.LayoutParams(0, -1, resto));
                textos.addView(barra);
            }
            linhaApp.addView(textos, new LinearLayout.LayoutParams(0, -2, 1));
            CheckBox cx = new CheckBox(this);
            cx.setButtonTintList(ColorStateList.valueOf(Color.WHITE));
            cx.setOnCheckedChangeListener((btn, marcado) -> procMarcados[pos] = marcado);
            linhaApp.addView(cx);
            processosLista.addView(linhaApp);
        }
    }

    private void acaoProcessos(boolean suspender) {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        Set<String> escolhidos = new HashSet<>();
        for (int i = 0; i < procPacotes.size(); i++) {
            if (procMarcados[i]) escolhidos.add(procPacotes.get(i));
        }
        if (escolhidos.isEmpty()) {
            aviso("Marque pelo menos um app na lista");
            return;
        }
        StringBuilder cmd = new StringBuilder();
        for (String pac : escolhidos) {
            cmd.append("am force-stop ").append(pac).append("; ");
            if (suspender) cmd.append("pm suspend --user 0 ").append(pac).append("; ");
        }
        if (suspender) {
            Set<String> ativos = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
            ativos.addAll(escolhidos);
            prefs.edit().putStringSet("susp_ativos", ativos).apply();
        }
        rodarComRam(cmd.toString(), suspender ? "Suspensão" : "Fechamento");
    }

    private boolean appInstalado(String pacote) {
        try {
            getPackageManager().getApplicationInfo(pacote, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean temModoJogo() {
        if (Build.VERSION.SDK_INT >= 31) return true;
        aviso("Precisa de Android 12 ou mais novo");
        return false;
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
        String propria = prefs.getString("down_" + pacote, "");
        String down = propria.isEmpty() ? prefs.getString("down_global", "") : propria;
        boolean fpsMax = prefs.getBoolean("fpsmax_" + pacote, false);
        int fpsMaxHz = fpsMax ? taxaMaxima() : 0;
        boolean bat = prefs.getBoolean("bat_" + pacote, false);
        fila.execute(() -> {
            StringBuilder cmd = new StringBuilder();
            // Só o Turbo reinicia o jogo; o Jogar aplica por cima do que está aberto
            if (turbo) {
                cmd.append("am force-stop ").append(pacote).append("; ");
            }
            int hzSalvo = prefs.getInt("hz", 0);
            if (hzSalvo > 0) {
                guardarModoOriginal();
                cmd.append(comandoHz(hzSalvo));
            }
            for (Map.Entry<String, String> en : ligarCmds.entrySet()) {
                if (prefs.getBoolean("opt_" + en.getKey(), false)) {
                    cmd.append(en.getValue()).append("; ");
                }
            }
            if (bat) cmd.append(comandoBateria(pacote, true));
            if (turbo) {
                // Turbo enxuto: só o que não mexe no jeito que o jogo desenha
                cmd.append("am set-standby-bucket ").append(pacote).append(" active; ");
                if (prefs.getBoolean("opt_boosterkill", false)) {
                    for (String booster : BOOSTERS) {
                        if (appInstalado(booster)) cmd.append("am force-stop ").append(booster).append("; ");
                    }
                }
                if (prefs.getBoolean("opt_espera_outros", false)) {
                    int n = 0;
                    for (String outro : procPacotes) {
                        if (n >= 10) break;
                        if (outro.equals(pacote) || jogos().contains(outro)) continue;
                        cmd.append("am set-standby-bucket ").append(outro).append(" rare; ");
                        n++;
                    }
                }
            }
            // Resolução e FPS do jogo: aplicados toda vez antes de abrir (Android 12+)
            boolean aplicaJogo = Build.VERSION.SDK_INT >= 31 && (!down.isEmpty() || fpsMaxHz > 0);
            if (aplicaJogo) {
                // O downscale só vale depois de reabrir o app
                cmd.append("am force-stop ").append(pacote).append("; ");
                cmd.append(comandoDownscale(pacote, down, fpsMaxHz));
            }
            String saida = cmd.length() == 0 ? "" : executar(cmd.toString());
            tela.post(() -> {
                if (bat) marcarBateria(pacote, true);
                log.setText(saida);
                startActivity(i);
                // depois do Turbo o jogo é novo, então o contador se reajusta
                if (turbo && FpsService.ligado) tela.postDelayed(this::ligarFps, 2500);
            });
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
        c.setPadding(40, 36, 40, 44);
        pintarCartao(c);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = 28;
        pai.addView(c, p);
        raiz = c;

        LinearLayout tituloLinha = linha();
        tituloLinha.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ptl = new LinearLayout.LayoutParams(-1, -2);
        ptl.bottomMargin = 18;
        c.addView(tituloLinha, ptl);
        View marcador = new View(this);
        GradientDrawable gm = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{DESTAQUE, 0xFF8B5CF6});
        gm.setCornerRadius(4);
        marcador.setBackground(gm);
        LinearLayout.LayoutParams pm = new LinearLayout.LayoutParams(8, 26);
        pm.rightMargin = 16;
        tituloLinha.addView(marcador, pm);
        TextView t = new TextView(this);
        t.setText(titulo);
        t.setTextSize(18);
        t.setTextColor(Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.01f);
        tituloLinha.addView(t);
    }

    private LinearLayout linha() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private void pintar(View v, int cor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(cor);
        g.setCornerRadius(26);
        v.setBackground(g);
    }

    // Igual a pintar(), mas com uma borda fina e discreta — dá profundidade aos cartões
    // sem precisar de sombra (sombra não fica bem em botão/fundo customizado no Android).
    private void pintarCartao(View v) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARTAO);
        g.setCornerRadius(30);
        g.setStroke(2, 0xFF2E2E3C);
        v.setBackground(g);
    }

    // Toque mexe 1 passo; segurando, repete e acelera (igual aos botões de DPI)
    private void repetirAoSegurar(final Button b, final Runnable passo) {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final long[] inicio = new long[1];
        final Runnable[] repetir = new Runnable[1];
        repetir[0] = () -> {
            long t = System.currentTimeMillis() - inicio[0];
            int vezes = t > 2000 ? 10 : t > 800 ? 5 : 1;
            for (int i = 0; i < vezes; i++) passo.run();
            h.postDelayed(repetir[0], t < 800 ? 150 : t < 2000 ? 80 : 40);
        };
        b.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    inicio[0] = System.currentTimeMillis();
                    passo.run();
                    h.postDelayed(repetir[0], 350);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(repetir[0]);
                    return true;
            }
            return true;
        });
    }

    private Button criarBotao(String s, Runnable acao) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14.5f);
        float densidadeBtn = getResources().getDisplayMetrics().density;
        b.setPadding(0, (int) (14 * densidadeBtn), 0, (int) (14 * densidadeBtn));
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
        s.setProgressTintList(ColorStateList.valueOf(DESTAQUE));
        s.setThumbTintList(ColorStateList.valueOf(DESTAQUE));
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

    private final List<Switch> opcoes = new ArrayList<>();

    // Liga ou desliga um contador (FPS ou temperatura). Para ligar, pede a permissão de aparecer sobre outros apps.
    private void opcaoContador(String titulo, String descricao, String chave, boolean padrao) {
        LinearLayout l = linha();
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, 12, 0, 12);
        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(titulo);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        TextView d = new TextView(this);
        d.setText(descricao);
        d.setTextSize(12);
        d.setTextColor(0xFF8A8A99);
        textos.addView(t);
        textos.addView(d);
        l.addView(textos, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean(chave, padrao));
        sw.setThumbTintList(ColorStateList.valueOf(DESTAQUE));
        sw.setTrackTintList(ColorStateList.valueOf(0xFF8A4A4A));
        sw.setOnCheckedChangeListener((x, ligado) -> {
            if (ligado && !Settings.canDrawOverlays(this)) {
                x.setChecked(false);
                aviso("Permita aparecer sobre outros apps para o contador");
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                return;
            }
            prefs.edit().putBoolean(chave, ligado).apply();
            FpsService.aplicar(this);
        });
        l.addView(sw);
        raiz.addView(l);
    }

    private void opcao(String titulo, String descricao, String chave, String ligar, String desligar) {
        LinearLayout l = linha();
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, 12, 0, 12);
        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(titulo);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        TextView d = new TextView(this);
        d.setText(descricao);
        d.setTextSize(12);
        d.setTextColor(0xFF8A8A99);
        textos.addView(t);
        textos.addView(d);
        l.addView(textos, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean("opt_" + chave, false));
        sw.setThumbTintList(ColorStateList.valueOf(DESTAQUE));
        sw.setTrackTintList(ColorStateList.valueOf(0xFF8A4A4A));
        sw.setOnCheckedChangeListener((x, ligado) -> {
            if (!pronto()) {
                if (ligado) {
                    x.setChecked(false);
                    aviso("Ative o Shizuku primeiro");
                }
                return;
            }
            prefs.edit().putBoolean("opt_" + chave, ligado).apply();
            rodar(ligado ? ligar : desligar);
        });
        l.addView(sw);
        raiz.addView(l);
        opcoes.add(sw);
        ligarCmds.put(chave, ligar);
        controles.add(sw);
    }

    // Igual opcao(), mas o comando é calculado na hora de ligar/desligar (ex: lista de jogos
    // que pode mudar depois). Por isso guarda o comando já pronto em ligarCmds só quando liga,
    // pra "restaurarEstadoSalvo" reaplicar o mesmo de antes ao reabrir o app.
    private void opcaoDinamica(String titulo, String descricao, String chave,
                               java.util.function.Supplier<String> ligarGen,
                               java.util.function.Supplier<String> desligarGen) {
        LinearLayout l = linha();
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, 12, 0, 12);
        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(titulo);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        TextView d = new TextView(this);
        d.setText(descricao);
        d.setTextSize(12);
        d.setTextColor(0xFF8A8A99);
        textos.addView(t);
        textos.addView(d);
        l.addView(textos, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean("opt_" + chave, false));
        sw.setThumbTintList(ColorStateList.valueOf(DESTAQUE));
        sw.setTrackTintList(ColorStateList.valueOf(0xFF8A4A4A));
        sw.setOnCheckedChangeListener((x, ligado) -> {
            if (!pronto()) {
                if (ligado) {
                    x.setChecked(false);
                    aviso("Ative o Shizuku primeiro");
                }
                return;
            }
            prefs.edit().putBoolean("opt_" + chave, ligado).apply();
            if (ligado) {
                String cmd = ligarGen.get();
                ligarCmds.put(chave, cmd);
                rodar(cmd);
            } else {
                ligarCmds.remove(chave);
                rodar(desligarGen.get());
            }
        });
        l.addView(sw);
        raiz.addView(l);
        opcoes.add(sw);
        ligarGeradores.put(chave, ligarGen);
        controles.add(sw);
    }

    // Switch que só guarda a preferência, sem mexer no celular na hora (usado no Turbo)
    private void interruptorSimples(String titulo, String descricao, String chave) {
        LinearLayout l = linha();
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, 12, 0, 12);
        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(titulo);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        TextView d = new TextView(this);
        d.setText(descricao);
        d.setTextSize(12);
        d.setTextColor(0xFF8A8A99);
        textos.addView(t);
        textos.addView(d);
        l.addView(textos, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean("opt_" + chave, false));
        sw.setThumbTintList(ColorStateList.valueOf(DESTAQUE));
        sw.setTrackTintList(ColorStateList.valueOf(0xFF8A4A4A));
        sw.setOnCheckedChangeListener((x, ligado) -> prefs.edit().putBoolean("opt_" + chave, ligado).apply());
        l.addView(sw);
        raiz.addView(l);
        opcoes.add(sw);
        controles.add(sw);
    }

    private void marcarDown() {
        String atual = prefs.getString("down_global", "");
        int[] vd = {100, 80, 70, 60, 50, 40, 30};
        for (int i = 0; i < botoesDown.size(); i++) {
            boolean marcado = vd[i] == 100 ? atual.isEmpty()
                    : atual.equals(String.format(Locale.US, "%.2f", vd[i] / 100f));
            pintar(botoesDown.get(i), marcado ? DESTAQUE : 0x00000000);
        }
    }

    private void escolherDown(int pct) {
        if (!pronto()) {
            aviso("Ative o Shizuku primeiro");
            return;
        }
        if (!temModoJogo()) return;
        if (pct == 100) {
            prefs.edit().remove("down_global").apply();
            StringBuilder cmd = new StringBuilder();
            for (String pacote : jogos()) {
                prefs.edit().remove("down_ok_" + pacote).apply();
                cmd.append("device_config delete game_overlay ").append(pacote)
                        .append("; am compat reset-all ").append(pacote).append("; ");
            }
            if (cmd.length() > 0) rodar(cmd.toString());
        } else {
            prefs.edit().putString("down_global", String.format(Locale.US, "%.2f", pct / 100f)).apply();
            aviso("Vale na próxima vez que abrir o jogo pelo app");
        }
        marcarDown();
    }


    private LinearLayout ladrilho(String rotulo, TextView valor, int cor) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setPadding(16, 24, 16, 24);
        pintar(l, FUNDO);
        TextView r = new TextView(this);
        r.setText(rotulo);
        r.setTextSize(11);
        r.setLetterSpacing(0.2f);
        r.setTextColor(0xFF8A8A99);
        r.setGravity(Gravity.CENTER);
        valor.setText("--");
        valor.setTextSize(44);
        valor.setTypeface(Typeface.DEFAULT_BOLD);
        valor.setTextColor(cor);
        valor.setGravity(Gravity.CENTER);
        l.addView(r);
        l.addView(valor);
        return l;
    }

    private LinearLayout.LayoutParams ladrilhoParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMargins(6, 12, 6, 12);
        return p;
    }

    private void mudarCampo(EditText e, int passo) {
        int atual;
        try {
            atual = Integer.parseInt(e.getText().toString().trim());
        } catch (NumberFormatException x) {
            try {
                atual = Integer.parseInt(larguraAtual.getText().toString());
            } catch (NumberFormatException y) {
                return;
            }
        }
        e.setText(String.valueOf(Math.max(320, Math.min(900, atual + passo))));
    }

    private void aviso(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
