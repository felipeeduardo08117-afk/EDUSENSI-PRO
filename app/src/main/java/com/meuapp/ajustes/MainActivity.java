package com.meuapp.ajustes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Point;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final ExecutorService fila = Executors.newSingleThreadExecutor();
    private static final int PEDIDO_SETA = 7;

    // Nunca são fechados nem suspensos por aqui
    private static final String[] PROTEGIDOS = {
            "com.meuapp.ajustes", "me.piebridge.brevent", "moe.shizuku.privileged.api",
            "com.android.systemui", "com.android.settings", "com.android.phone",
            "com.android.server.telecom", "com.sec.android.app.launcher",
            "com.samsung.android.incallui", "com.google.android.gms", "com.android.inputmethod.latin",
            "com.sec.android.inputmethod", "com.samsung.android.honeyboard"};

    private static final String[][] ABAS = {
            {"jogos", "Jogos"}, {"tela", "Tela"}, {"desempenho", "Desempenho"},
            {"mapeador", "Mapeador"}, {"limpeza", "Limpeza"}, {"ajustes", "Ajustes"}};

    private static class App {
        String pacote, nome;
        Drawable icone;
        boolean baixado;
    }

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Estilo.Fundo fundo;
    private View veu;
    private TextView estado;
    private LinearLayout pagina;
    private ScrollView rolagem;
    private String aba = "jogos";
    private final List<App> apps = new ArrayList<>();
    private final Set<String> escolhidos = new HashSet<>();
    private final Set<String> rodando = new HashSet<>();
    private boolean mostrarTodos = false;
    private String ultimoResultado = "Nenhum comando ainda.";
    private TextView larguraTexto;

    // ---------- confirmação da largura ----------
    private AlertDialog dialogoDpi;
    private String voltarDpi;
    private int segundos;
    private final Runnable contagem = new Runnable() {
        @Override
        public void run() {
            if (--segundos <= 0) {
                desfazerLargura();
                return;
            }
            if (dialogoDpi != null) dialogoDpi.setMessage("Volta sozinho em " + segundos + " s.");
            ui.postDelayed(this, 1000);
        }
    };

    private final Shizuku.OnBinderReceivedListener ligou = this::atualizarStatus;
    private final Shizuku.OnBinderDeadListener caiu = this::atualizarStatus;
    private final Shizuku.OnRequestPermissionResultListener resposta = (c, r) -> atualizarStatus();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("config", MODE_PRIVATE);
        if (b != null) aba = b.getString("aba", "jogos");
        lerApps();
        montarTela();
        if (b == null) abertura();
        Shizuku.addBinderReceivedListenerSticky(ligou);
        Shizuku.addBinderDeadListener(caiu);
        Shizuku.addRequestPermissionResultListener(resposta);
    }

    // Tela de carregamento: fundo listrado animado, ícone e barra
    private void abertura() {
        FrameLayout tela = new FrameLayout(this);
        tela.setClickable(true);
        Estilo.Fundo listras = new Estilo.Fundo(this);
        tela.addView(listras, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout meio = vertical();
        meio.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        meio.addView(logo, new LinearLayout.LayoutParams(dp(120), dp(120)));
        TextView nome = Estilo.texto(this, "EduSense Pro", 28, Estilo.TEXTO, true);
        nome.setGravity(Gravity.CENTER);
        nome.setPadding(0, dp(12), 0, dp(16));
        meio.addView(nome);
        View trilho = new View(this);
        trilho.setBackground(Estilo.degrade(this, 4));
        trilho.setPivotX(0);
        trilho.setScaleX(0f);
        meio.addView(trilho, new LinearLayout.LayoutParams(dp(220), dp(6)));
        tela.addView(meio, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        addContentView(tela, new FrameLayout.LayoutParams(-1, -1));
        listras.andar(true);
        trilho.animate().scaleX(1f).setDuration(1500);
        logo.setScaleX(0.6f);
        logo.setScaleY(0.6f);
        logo.animate().scaleX(1f).scaleY(1f).setDuration(600);
        tela.postDelayed(() -> tela.animate().alpha(0f).setDuration(350).withEndAction(() -> {
            listras.andar(false);
            ViewGroup pai = (ViewGroup) tela.getParent();
            if (pai != null) pai.removeView(tela);
        }), 1600);
    }

    // O ícone da casa do mapeador volta para o começo do app
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getBooleanExtra("inicio", false)) aba = "jogos";
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putString("aba", aba);
    }

    // Fora da tela o app não faz nada: animação parada e nenhum relógio ligado
    @Override
    protected void onResume() {
        super.onResume();
        if (fundo != null) fundo.andar(prefs.getBoolean("fundo_animado", true));
        atualizarStatus();
        mostrar(aba);
    }

    @Override
    protected void onPause() {
        if (fundo != null) fundo.andar(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(ligou);
        Shizuku.removeBinderDeadListener(caiu);
        Shizuku.removeRequestPermissionResultListener(resposta);
        if (dialogoDpi != null) desfazerLargura();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        montarTela();
        fundo.andar(prefs.getBoolean("fundo_animado", true));
    }

    // ------------------------------------------------------------------
    // Estrutura: abas à esquerda (em pé e deitado)
    // ------------------------------------------------------------------
    private int dp(int v) {
        return Estilo.dp(this, v);
    }

    private boolean deitado() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void montarTela() {
        FrameLayout raiz = new FrameLayout(this);
        fundo = new Estilo.Fundo(this);
        raiz.addView(fundo, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout linha = new LinearLayout(this);
        ScrollView lado = new ScrollView(this);
        lado.setBackgroundColor(0xE6050308);
        lado.addView(menu());
        linha.addView(lado, new LinearLayout.LayoutParams(dp(deitado() ? 180 : 96), -1));
        rolagem = new ScrollView(this);
        pagina = new LinearLayout(this);
        pagina.setOrientation(LinearLayout.VERTICAL);
        pagina.setPadding(dp(14), dp(16), dp(14), dp(40));
        rolagem.addView(pagina);
        linha.addView(rolagem, new LinearLayout.LayoutParams(0, -1, 1f));
        raiz.addView(linha);

        FrameLayout v = new FrameLayout(this);
        v.setBackgroundColor(0xE0000000);
        v.setClickable(true);
        LinearLayout caixa = vertical();
        caixa.setPadding(dp(22), dp(22), dp(22), dp(22));
        caixa.setBackground(Estilo.fundo(this, 0xFF120D1C, 24, Estilo.ROXO));
        caixa.addView(Estilo.texto(this, "Conecte o Shizuku", 19, Estilo.TEXTO, true));
        caixa.addView(nota("1. Abra o app Shizuku e toque em Iniciar.\n2. Volte aqui e toque no botão abaixo."));
        caixa.addView(Estilo.botao(this, "Conectar ao Shizuku", true, this::pedirPermissao));
        v.addView(caixa, new FrameLayout.LayoutParams(dp(300), -2, Gravity.CENTER));
        veu = v;
        raiz.addView(veu);
        setContentView(raiz);
        atualizarStatus();
        mostrar(aba);
    }

    private final Map<String, LinearLayout> botoesMenu = new HashMap<>();

    private LinearLayout menu() {
        botoesMenu.clear();
        LinearLayout m = vertical();
        m.setPadding(dp(6), dp(14), dp(6), dp(14));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        m.addView(logo, new LinearLayout.LayoutParams(-1, dp(54)));
        TextView nome = Estilo.texto(this, "EduSense", 14, Estilo.TEXTO, true);
        nome.setGravity(Gravity.CENTER);
        m.addView(nome);
        TextView pro = Estilo.texto(this, "P R O", 10, Estilo.LILAS, true);
        pro.setGravity(Gravity.CENTER);
        m.addView(pro);

        estado = Estilo.texto(this, "", 11, Estilo.AMBAR, true);
        estado.setGravity(Gravity.CENTER);
        estado.setPadding(dp(4), dp(8), dp(4), dp(8));
        estado.setOnClickListener(x -> pedirPermissao());
        m.addView(estado, margens(10));

        for (int i = 0; i < ABAS.length; i++) {
            final String chave = ABAS[i][0];
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(deitado() ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            b.setGravity(deitado() ? Gravity.CENTER_VERTICAL : Gravity.CENTER);
            b.setPadding(dp(deitado() ? 14 : 2), dp(10), dp(2), dp(10));
            b.addView(new Estilo.Icone(this, chave), new LinearLayout.LayoutParams(dp(26), dp(26)));
            TextView t = Estilo.texto(this, ABAS[i][1], deitado() ? 14 : 11, Estilo.TEXTO, true);
            t.setSingleLine(true);
            t.setPadding(dp(deitado() ? 12 : 0), dp(deitado() ? 0 : 4), 0, 0);
            b.addView(t);
            b.setOnClickListener(x -> {
                Estilo.animar(x);
                mostrar(chave);
                rolagem.scrollTo(0, 0);
            });
            m.addView(b, margens(6));
            botoesMenu.put(chave, b);
        }
        return m;
    }

    private void mostrar(String chave) {
        if (pagina == null) return;
        aba = chave;
        for (Map.Entry<String, LinearLayout> e : botoesMenu.entrySet()) {
            e.getValue().setBackground(e.getKey().equals(chave) ? Estilo.degrade(this, 16) : null);
        }
        int y = rolagem.getScrollY();
        pagina.removeAllViews();
        larguraTexto = null;
        switch (chave) {
            case "tela": paginaTela(); break;
            case "desempenho": paginaDesempenho(); break;
            case "mapeador": paginaMapeador(); break;
            case "limpeza": paginaLimpeza(); break;
            case "ajustes": paginaAjustes(); break;
            default: paginaJogos();
        }
        rolagem.post(() -> rolagem.scrollTo(0, y));
    }

    private void redesenhar() {
        mostrar(aba);
    }

    // ------------------------------------------------------------------
    // Peças
    // ------------------------------------------------------------------
    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams margens(int topo) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(topo), 0, 0);
        return p;
    }

    private void titulo(String t, String s) {
        pagina.addView(Estilo.texto(this, t, 25, Estilo.TEXTO, true));
        pagina.addView(nota(s));
    }

    private TextView nota(String s) {
        TextView t = Estilo.texto(this, s, 13, Estilo.SUB, false);
        t.setPadding(0, dp(4), 0, dp(8));
        return t;
    }

    private LinearLayout cartao(String titulo) {
        LinearLayout c = vertical();
        c.setPadding(dp(14), dp(13), dp(14), dp(14));
        c.setBackground(Estilo.fundo(this, Estilo.CARTAO, 20, Estilo.BORDA));
        if (titulo != null) {
            TextView t = Estilo.texto(this, titulo, 16, Estilo.LILAS, true);
            t.setPadding(0, 0, 0, dp(4));
            c.addView(t);
        }
        pagina.addView(c, margens(10));
        return c;
    }

    private void botoes(LinearLayout pai, View... vs) {
        LinearLayout l = null;
        int porLinha = deitado() ? 4 : 2;
        for (int i = 0; i < vs.length; i++) {
            if (i % porLinha == 0) {
                l = new LinearLayout(this);
                pai.addView(l, margens(8));
            }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1f);
            p.setMargins(dp(3), 0, dp(3), 0);
            l.addView(vs[i], p);
        }
    }

    private TextView botao(String s, boolean marcado, Runnable acao) {
        return Estilo.botao(this, s, marcado, acao);
    }

    private void interruptor(LinearLayout pai, String nome, String dica, boolean ligado, Consumer<Boolean> acao) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout textos = vertical();
        textos.addView(Estilo.texto(this, nome, 14, Estilo.TEXTO, true));
        if (dica != null) textos.addView(Estilo.texto(this, dica, 12, Estilo.SUB, false));
        l.addView(textos, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(ligado);
        sw.setThumbTintList(cores(Estilo.ROXO, 0xFFBBBBBB));
        sw.setTrackTintList(cores(0x99A855F7, 0x55FFFFFF));
        sw.setOnCheckedChangeListener((v, on) -> acao.accept(on));
        l.addView(sw);
        pai.addView(l, margens(10));
    }

    private ColorStateList cores(int ligado, int desligado) {
        return new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ligado, desligado});
    }

    private void deslizante(LinearLayout pai, String nome, int min, int max, int valor, String unidade,
                            IntConsumer soltou) {
        TextView t = Estilo.texto(this, nome + ": " + valor + unidade, 14, Estilo.TEXTO, true);
        pai.addView(t, margens(10));
        SeekBar b = new SeekBar(this);
        b.setMax(max - min);
        b.setProgress(Math.max(0, Math.min(max - min, valor - min)));
        b.setThumbTintList(ColorStateList.valueOf(Estilo.ROXO));
        b.setProgressTintList(ColorStateList.valueOf(Estilo.ROXO));
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean doUsuario) {
                t.setText(nome + ": " + (p + min) + unidade);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                soltou.accept(s.getProgress() + min);
            }
        });
        pai.addView(b, margens(4));
    }

    private void aviso(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------
    // Shizuku
    // ------------------------------------------------------------------
    private void pedirPermissao() {
        try {
            if (!Shizuku.pingBinder()) aviso("Abra o app Shizuku e toque em Iniciar");
            else if (!Nucleo.pronto()) Shizuku.requestPermission(1);
        } catch (Throwable e) {
            aviso("Shizuku indisponível");
        }
        atualizarStatus();
    }

    private void atualizarStatus() {
        ui.post(() -> {
            boolean ok = Nucleo.pronto();
            if (veu != null) veu.setVisibility(ok ? View.GONE : View.VISIBLE);
            if (estado == null) return;
            estado.setText(ok ? "● Shizuku\nconectado" : "● Shizuku\ndesligado");
            estado.setTextColor(ok ? Estilo.VERDE : Estilo.AMBAR);
            estado.setBackground(Estilo.fundo(this, ok ? 0x2222C55E : 0x22FBBF24, 12,
                    ok ? Estilo.VERDE : Estilo.AMBAR));
        });
    }

    private void rodar(String cmd, Consumer<String> depois) {
        if (!Nucleo.pronto()) {
            aviso("Conecte o Shizuku primeiro");
            return;
        }
        fila.execute(() -> {
            String saida = Nucleo.executar(cmd);
            ui.post(() -> {
                ultimoResultado = saida.trim().isEmpty() ? "Comando executado." : saida.trim();
                if (depois != null) depois.accept(saida);
            });
        });
    }

    // ------------------------------------------------------------------
    // Lista de apps
    // ------------------------------------------------------------------
    private void lerApps() {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            List<App> lista = new ArrayList<>();
            Set<String> vistos = new HashSet<>();
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
                String p = r.activityInfo.packageName;
                if (p.equals(getPackageName()) || !vistos.add(p)) continue;
                App a = new App();
                a.pacote = p;
                a.nome = r.loadLabel(pm).toString();
                a.icone = r.loadIcon(pm);
                a.baixado = (r.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0;
                lista.add(a);
            }
            Collections.sort(lista, (x, y) -> x.nome.compareToIgnoreCase(y.nome));
            ui.post(() -> {
                apps.clear();
                apps.addAll(lista);
                redesenhar();
            });
        }).start();
    }

    private App app(String pacote) {
        for (App a : apps) {
            if (a.pacote.equals(pacote)) return a;
        }
        return null;
    }

    private List<String> jogos() {
        List<String> l = new ArrayList<>(prefs.getStringSet("jogos", new HashSet<>()));
        Collections.sort(l);
        return l;
    }

    private void gravarConjunto(String chave, Set<String> v) {
        prefs.edit().putStringSet(chave, new HashSet<>(v)).apply();
    }

    private LinearLayout linhaApp(App a, String sub, boolean marcado, Runnable toque) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(10), dp(10), dp(10), dp(10));
        l.setBackground(Estilo.fundo(this, marcado ? 0x887C3AED : 0x14FFFFFF, 14,
                marcado ? Estilo.ROXO : 0x22FFFFFF));
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(a.icone);
        l.addView(ic, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout t = vertical();
        t.setPadding(dp(10), 0, 0, 0);
        t.addView(Estilo.texto(this, a.nome, 14, Estilo.TEXTO, true));
        if (sub != null) t.addView(Estilo.texto(this, sub, 12, Estilo.SUB, false));
        l.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (marcado) l.addView(Estilo.texto(this, "✓", 18, Estilo.TEXTO, true));
        l.setOnClickListener(v -> {
            Estilo.animar(v);
            toque.run();
        });
        return l;
    }

    // ------------------------------------------------------------------
    // Jogos
    // ------------------------------------------------------------------
    private boolean escolhendoJogo = false;

    private void paginaJogos() {
        titulo("Meus jogos", "Escolha o jogo e toque em Jogar. O jogo não é reiniciado.");
        List<String> meus = jogos();
        for (String p : meus) {
            App a = app(p);
            if (a == null) continue;
            LinearLayout c = cartao(null);
            LinearLayout topo = new LinearLayout(this);
            topo.setGravity(Gravity.CENTER_VERTICAL);
            ImageView ic = new ImageView(this);
            ic.setImageDrawable(a.icone);
            topo.addView(ic, new LinearLayout.LayoutParams(dp(54), dp(54)));
            TextView n = Estilo.texto(this, a.nome, 17, Estilo.TEXTO, true);
            n.setPadding(dp(12), 0, 0, 0);
            topo.addView(n);
            c.addView(topo);
            botoes(c, botao("▶  Jogar", true, () -> jogar(p)));
            interruptor(c, "Usar mapeador", "Teclado e mouse dentro deste jogo",
                    prefs.getBoolean("mapa_on_" + p, true),
                    on -> prefs.edit().putBoolean("mapa_on_" + p, on).apply());
            interruptor(c, "Abrir o mapeador sozinho", "Quando o jogo abrir por fora do EduSense",
                    prefs.getBoolean("auto_" + p, false),
                    on -> prefs.edit().putBoolean("auto_" + p, on).apply());
            botoes(c,
                    botao("Otimizar (1 vez)", false, () -> otimizar(p)),
                    botao("Remover", false, () -> {
                        Set<String> s = new HashSet<>(jogos());
                        s.remove(p);
                        gravarConjunto("jogos", s);
                        prefs.edit().remove("auto_" + p).apply();
                        redesenhar();
                    }));
        }

        LinearLayout c = cartao("Adicionar jogo");
        botoes(c, botao(escolhendoJogo ? "Fechar lista" : "+ Escolher jogo", !escolhendoJogo, () -> {
            escolhendoJogo = !escolhendoJogo;
            redesenhar();
        }));
        if (!escolhendoJogo) return;
        for (App a : apps) {
            if (!a.baixado || meus.contains(a.pacote)) continue;
            c.addView(linhaApp(a, null, false, () -> {
                Set<String> s = new HashSet<>(jogos());
                s.add(a.pacote);
                gravarConjunto("jogos", s);
                escolhendoJogo = false;
                redesenhar();
            }), margens(8));
        }
    }

    private void jogar(String pacote) {
        boolean mapear = prefs.getBoolean("mapa_on_" + pacote, true);
        if (mapear && MapeadorService.ativo == null) {
            aviso("Ative o mapeador na aba Mapeador (ou desligue 'Usar mapeador')");
            mostrar("mapeador");
            return;
        }
        Intent i = getPackageManager().getLaunchIntentForPackage(pacote);
        if (i == null) {
            aviso("Não consegui abrir esse jogo");
            return;
        }
        // o contador é ligado antes de sair do app
        if (FpsService.algumAtivo(prefs) && !FpsService.ligado && Settings.canDrawOverlays(this)) {
            startForegroundService(new Intent(this, FpsService.class));
        }
        startActivity(i);
        if (mapear) {
            final MapeadorService s = MapeadorService.ativo;
            new Handler(Looper.getMainLooper()).postDelayed(() -> s.abrirOverlay(pacote), 1500);
        }
    }

    private void otimizar(String pacote) {
        new AlertDialog.Builder(this)
                .setTitle("Otimizar jogo")
                .setMessage("O Android recompila o jogo para carregar mais leve. Leva alguns minutos e o celular "
                        + "esquenta um pouco. Faça uma vez depois de cada atualização do jogo, sem estar jogando.")
                .setPositiveButton("Começar", (d, w) -> {
                    aviso("Otimizando... aguarde o aviso de pronto");
                    rodar("cmd package compile -m speed -f " + pacote,
                            s -> aviso(s.contains("Success") ? "Jogo otimizado" : "Resultado em Ajustes"));
                })
                .setNegativeButton("Agora não", null)
                .show();
    }

    // ------------------------------------------------------------------
    // Tela
    // ------------------------------------------------------------------
    private void paginaTela() {
        titulo("Tela", "Largura mínima, taxa de atualização, toque e contador.");

        LinearLayout c = cartao("Largura mínima (DPI)");
        final int[] alvo = {prefs.getInt("larg_dp", 411)};
        larguraTexto = Estilo.texto(this, "Agora: lendo...", 13, Estilo.CIANO, true);
        c.addView(larguraTexto);
        deslizante(c, "Escolher", 320, 900, alvo[0], " dp", v -> {
            alvo[0] = v;
            prefs.edit().putInt("larg_dp", v).apply();
        });
        botoes(c, botao("Aplicar", true, () -> aplicarLargura(alvo[0])),
                botao("Restaurar", false, this::restaurarLargura));
        lerLargura();

        c = cartao("Taxa de atualização");
        float maior = 60;
        for (float t : getWindowManager().getDefaultDisplay().getSupportedRefreshRates()) maior = Math.max(maior, t);
        final float max = maior;
        int hz = prefs.getInt("hz_escolhido", -1);
        botoes(c, botao("60 Hz", hz == 0, () -> aplicarHz(0, 60)),
                botao("120 Hz", hz == 1, () -> aplicarHz(1, 120)),
                botao("Máximo (" + Math.round(max) + ")", hz == 2, () -> aplicarHz(2, max)));

        c = cartao("Toque e animações");
        interruptor(c, "Remover animações", "O sistema fica mais rápido de navegar",
                prefs.getBoolean("anim_off", false), this::animacoes);
        deslizante(c, "Atraso do toque longo", 100, 600, prefs.getInt("atraso", 400), " ms", v -> {
            prefs.edit().putInt("atraso", v).apply();
            rodar("settings put secure long_press_timeout " + v, null);
        });
        deslizante(c, "Velocidade do ponteiro", -7, 7, prefs.getInt("ponteiro", 0), "", v -> {
            prefs.edit().putInt("ponteiro", v).apply();
            rodar("settings put system pointer_speed " + v, null);
        });

        c = cartao("Contador de FPS e temperatura");
        c.addView(nota("Estilo BlueStacks, preto e branco. Arraste o contador para mudar de lugar. "
                + "Desligado, não usa nada do processador."));
        TextView prev = Estilo.texto(this, " FPS 60   T 44° ", 13, 0xFFFFFFFF, true);
        prev.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        prev.setBackgroundColor(0xFF000000);
        c.addView(prev, new LinearLayout.LayoutParams(-2, -2));
        interruptor(c, "Mostrar FPS", null, prefs.getBoolean("fps_on", false), on -> {
            prefs.edit().putBoolean("fps_on", on).apply();
            atualizarContador();
        });
        interruptor(c, "Mostrar temperatura", "O ponto mais quente do processador/GPU",
                prefs.getBoolean("temp_on", false), on -> {
                    prefs.edit().putBoolean("temp_on", on).apply();
                    atualizarContador();
                });
        deslizante(c, "Tamanho", 10, 24, prefs.getInt("fps_tamanho", 14), "", v -> {
            prefs.edit().putInt("fps_tamanho", v).apply();
            atualizarContador();
        });
    }

    private void atualizarContador() {
        if (!FpsService.algumAtivo(prefs)) {
            stopService(new Intent(this, FpsService.class));
        } else if (!Settings.canDrawOverlays(this)) {
            aviso("Permita 'Sobrepor a outros apps' para o contador");
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } else {
            FpsService.aplicar(getApplicationContext());
        }
    }

    private void animacoes(boolean desligar) {
        prefs.edit().putBoolean("anim_off", desligar).apply();
        String n = desligar ? "0" : "1";
        rodar("settings put global window_animation_scale " + n
                + "; settings put global transition_animation_scale " + n
                + "; settings put global animator_duration_scale " + n, null);
    }

    private void aplicarHz(int escolha, float pico) {
        if (!Nucleo.pronto()) return;
        prefs.edit().putInt("hz_escolhido", escolha).apply();
        redesenhar();
        // modo 0 = Padrão (60), 1 = Adaptável, 2 = Alto: é o que a tela de Configurações da Samsung mostra
        String guardar = prefs.contains("modo_original") ? "" : "settings get secure refresh_rate_mode";
        fila.execute(() -> {
            if (!guardar.isEmpty()) {
                String atual = Nucleo.executar(guardar).trim();
                if (atual.matches("\\d+")) prefs.edit().putString("modo_original", atual).apply();
            }
            String cmd = escolha == 0
                    ? "settings put secure refresh_rate_mode 0; settings delete system peak_refresh_rate; "
                    + "settings delete system min_refresh_rate"
                    : "settings put secure refresh_rate_mode " + escolha
                    + "; settings put system peak_refresh_rate " + pico
                    + "; settings put system min_refresh_rate " + (escolha == 2 ? pico : 60f);
            String s = Nucleo.executar(cmd);
            ui.post(() -> {
                ultimoResultado = s.trim();
                aviso("Taxa aplicada");
            });
        });
    }

    // Largura mínima que o sistema está usando (igual às Opções do desenvolvedor)
    private static int larguraAtual() {
        Matcher m = Pattern.compile("sw(\\d+)dp").matcher(Nucleo.executar("am get-config"));
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private void lerLargura() {
        final TextView alvo = larguraTexto;
        if (!Nucleo.pronto() || alvo == null) return;
        fila.execute(() -> {
            int sw = larguraAtual();
            ui.post(() -> alvo.setText(sw == 0 ? "Agora: não consegui ler" : "Agora: " + sw + " dp"));
        });
    }

    private static int numero(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private void aplicarLargura(int alvo) {
        if (!Nucleo.pronto()) return;
        fila.execute(() -> {
            String s = Nucleo.executar("wm size; wm density");
            String tam = s.contains("Override size") ? "Override size: " : "Physical size: ";
            int a = numero(s, tam + "(\\d+)x"), b = numero(s, tam + "\\d+x(\\d+)");
            int lado = Math.min(a, b);
            if (lado == 0) return;
            int antiga = numero(s, "Override density: (\\d+)");
            String voltar = antiga > 0 ? "wm density " + antiga : "wm density reset";
            if (!prefs.contains("dpi_original")) prefs.edit().putString("dpi_original", voltar).apply();
            // ajusta até o sistema informar exatamente a largura pedida
            int dens = lado * 160 / alvo;
            for (int t = 0; t < 4; t++) {
                Nucleo.executar("wm density " + dens);
                int sw = larguraAtual();
                if (sw == 0 || sw == alvo) break;
                int novo = Math.round(dens * (float) sw / alvo);
                if (novo == dens) break;
                dens = novo;
            }
            Nucleo.executar("wm density " + dens);
            ui.post(() -> confirmarLargura(voltar));
        });
    }

    private void confirmarLargura(String voltar) {
        voltarDpi = voltar;
        segundos = 10;
        dialogoDpi = new AlertDialog.Builder(this)
                .setTitle("Manter essa largura?")
                .setMessage("Volta sozinho em 10 s.")
                .setCancelable(false)
                .setPositiveButton("Manter", (d, w) -> {
                    ui.removeCallbacks(contagem);
                    dialogoDpi = null;
                    lerLargura();
                })
                .setNegativeButton("Voltar", (d, w) -> desfazerLargura())
                .show();
        ui.removeCallbacks(contagem);
        ui.postDelayed(contagem, 1000);
    }

    private void desfazerLargura() {
        ui.removeCallbacks(contagem);
        if (dialogoDpi != null) dialogoDpi.dismiss();
        dialogoDpi = null;
        if (voltarDpi != null) rodar(voltarDpi, s -> lerLargura());
    }

    private void restaurarLargura() {
        String o = prefs.getString("dpi_original", null);
        if (o == null) {
            aviso("O app ainda não mudou a largura");
            return;
        }
        rodar(o, s -> {
            prefs.edit().remove("dpi_original").apply();
            lerLargura();
            aviso("Largura restaurada");
        });
    }

    // ------------------------------------------------------------------
    // Desempenho
    // ------------------------------------------------------------------
    private void paginaDesempenho() {
        titulo("Desempenho", "Só ajustes leves: nada aqui força o processador nem fica rodando escondido. "
                + "O que você ligar fica ligado até desligar aqui.");

        LinearLayout c = cartao("Modo jogo completo");
        interruptor(c, "Ligar tudo de uma vez", "Os quatro ajustes abaixo",
                prefs.getBoolean("booster", false), on -> {
                    prefs.edit().putBoolean("booster", on).apply();
                    animacoes(on);
                    naoPerturbe(on);
                    busca(on);
                    modoJogo(on);
                    ui.postDelayed(this::redesenhar, 250);
                });

        c = cartao("Ajustes");
        interruptor(c, "Remover animações", "Menos trabalho na troca de telas",
                prefs.getBoolean("anim_off", false), this::animacoes);
        interruptor(c, "Não perturbe", "Sem avisos pulando na frente do jogo",
                prefs.getBoolean("dnd", false), this::naoPerturbe);
        interruptor(c, "Parar busca de Wi‑Fi e Bluetooth", "Pode reduzir pequenas travadas de rede",
                prefs.getBoolean("busca_off", false), this::busca);
        interruptor(c, "Modo jogo do Android", "Pede desempenho para os jogos da lista (se o jogo aceitar)",
                prefs.getBoolean("modo_jogo", false), this::modoJogo);
        interruptor(c, "Bateria sem restrição nos jogos", "O Android não limita o jogo em segundo plano",
                prefs.getBoolean("bateria", false), this::bateria);

        c = cartao("Resolução");
        c.addView(nota("Menor resolução = menos peso. 'No celular todo' muda tudo; 'Só nos jogos' muda só os "
                + "jogos da lista (alguns jogos ignoram)."));
        final int[] pct = {prefs.getInt("res_pct", 100)};
        Point t = new Point();
        getWindowManager().getDefaultDisplay().getRealSize(t);
        TextView medida = Estilo.texto(this, "", 13, Estilo.CIANO, true);
        c.addView(medida);
        deslizante(c, "Nitidez", 50, 100, pct[0], "%", v -> {
            pct[0] = Math.round(v / 5f) * 5;
            prefs.edit().putInt("res_pct", pct[0]).apply();
            redesenhar();
        });
        fila.execute(() -> {
            String s = Nucleo.pronto() ? Nucleo.executar("wm size") : "";
            int a = numero(s, "Physical size: (\\d+)x"), b = numero(s, "Physical size: \\d+x(\\d+)");
            ui.post(() -> medida.setText(a == 0 ? "" : "Vai ficar: " + a * pct[0] / 100 + " x " + b * pct[0] / 100
                    + "   (original " + a + " x " + b + ")"));
        });
        botoes(c, botao("No celular todo", false, () -> resolucaoGeral(pct[0])),
                botao("Só nos jogos", false, () -> resolucaoJogos(pct[0])),
                botao("Deixar original", true, this::resolucaoOriginal));
    }

    private void naoPerturbe(boolean on) {
        prefs.edit().putBoolean("dnd", on).apply();
        rodar("cmd notification set_dnd " + (on ? "priority" : "off"), null);
    }

    private void busca(boolean desligar) {
        prefs.edit().putBoolean("busca_off", desligar).apply();
        String v = desligar ? "0" : "1";
        rodar("settings put global wifi_scan_always_enabled " + v
                + "; settings put global ble_scan_always_enabled " + v, null);
    }

    private void modoJogo(boolean on) {
        prefs.edit().putBoolean("modo_jogo", on).apply();
        StringBuilder c = new StringBuilder();
        for (String p : jogos()) c.append("cmd game mode ").append(on ? "performance " : "standard ").append(p).append("; ");
        if (c.length() == 0) aviso("Adicione um jogo na aba Jogos");
        else rodar(c.toString(), null);
    }

    private void bateria(boolean on) {
        prefs.edit().putBoolean("bateria", on).apply();
        StringBuilder c = new StringBuilder();
        for (String p : jogos()) {
            c.append("cmd appops set ").append(p).append(" RUN_ANY_IN_BACKGROUND ").append(on ? "allow" : "default")
                    .append("; dumpsys deviceidle whitelist ").append(on ? "+" : "-").append(p).append("; ");
        }
        if (c.length() == 0) aviso("Adicione um jogo na aba Jogos");
        else rodar(c.toString(), null);
    }

    private void resolucaoGeral(int pct) {
        rodar("wm size", s -> {
            int a = numero(s, "Physical size: (\\d+)x"), b = numero(s, "Physical size: \\d+x(\\d+)");
            if (a == 0) return;
            prefs.edit().putBoolean("res_geral", true).apply();
            rodar("wm size " + (a * pct / 100 / 2 * 2) + "x" + (b * pct / 100 / 2 * 2),
                    r -> aviso("Aplicado no celular todo. A largura em dp pode mudar."));
        });
    }

    private void resolucaoJogos(int pct) {
        if (jogos().isEmpty()) {
            aviso("Adicione um jogo na aba Jogos");
            return;
        }
        StringBuilder c = new StringBuilder();
        for (String p : jogos()) {
            c.append("am compat reset-all ").append(p).append("; ");
            if (pct <= 90) {
                c.append("am compat enable DOWNSCALE_").append(pct).append(' ').append(p)
                        .append("; am compat enable DOWNSCALED ").append(p).append("; ");
            }
        }
        prefs.edit().putStringSet("reduzidos", new HashSet<>(jogos())).apply();
        rodar(c.toString(), s -> aviso("Aplicado. Abra o jogo de novo."));
    }

    private void resolucaoOriginal() {
        StringBuilder c = new StringBuilder("wm size reset");
        for (String p : prefs.getStringSet("reduzidos", new HashSet<>())) c.append("; am compat reset-all ").append(p);
        prefs.edit().remove("reduzidos").remove("res_geral").apply();
        rodar(c.toString(), s -> aviso("Resolução original"));
    }

    // ------------------------------------------------------------------
    // Mapeador
    // ------------------------------------------------------------------
    private void paginaMapeador() {
        titulo("Mapeador", "Teclado e mouse viram toques. A edição é feita dentro do jogo, no botão E.");
        LinearLayout c = cartao("Ativação");
        boolean acess = MapeadorService.ativo != null;
        boolean sobre = Settings.canDrawOverlays(this);
        c.addView(Estilo.texto(this, (acess ? "✓ " : "✗ ") + "Serviço do mapeador", 14,
                acess ? Estilo.VERDE : Estilo.AMBAR, true), margens(6));
        c.addView(Estilo.texto(this, (sobre ? "✓ " : "✗ ") + "Sobrepor a outros apps (contador)", 14,
                sobre ? Estilo.VERDE : Estilo.AMBAR, true), margens(4));
        botoes(c, botao("Ativar tudo sozinho", !acess, this::ativarTudo),
                botao("Abrir Acessibilidade", false,
                        () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));

        c = cartao("Como usar");
        c.addView(nota("1. Na aba Jogos, adicione o jogo e toque em Jogar.\n"
                + "2. Dentro do jogo, toque no botão E.\n"
                + "3. Adicione os botões, arraste até o lugar e escolha as teclas.\n"
                + "4. Toque em ✓ Jogar.\n\n"
                + "Tecla ' (abaixo do Esc): troca entre SETA (menus) e MIRA (jogo).\n"
                + "F1: mostra ou esconde o botão E.\nF2: esconde o HUD.\n"
                + "Essas teclas podem ser trocadas no botão E.\n\n"
                + "Atenção: alguns jogos, como o Free Fire, podem punir a conta por usar mapeador."));

        c = cartao("Seta do mouse");
        c.addView(nota("Cor, tamanho e velocidade ficam no botão E, dentro do jogo. Aqui você pode usar uma imagem."));
        botoes(c, botao("Importar seta PNG", false, () -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("image/png");
                    startActivityForResult(i, PEDIDO_SETA);
                }),
                botao("Seta padrão", false, () -> {
                    prefs.edit().putBoolean("seta_skin_ativa", false).apply();
                    aviso("Seta padrão");
                }));
    }

    private void ativarTudo() {
        String nome = new ComponentName(this, MapeadorService.class).flattenToString();
        rodar("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow; "
                + "atual=$(settings get secure enabled_accessibility_services); "
                + "case \"$atual\" in *" + getPackageName() + "/*) ;; "
                + "null|'') settings put secure enabled_accessibility_services " + nome + " ;; "
                + "*) settings put secure enabled_accessibility_services \"$atual:" + nome + "\" ;; esac; "
                + "settings put secure accessibility_enabled 1", s -> ui.postDelayed(this::redesenhar, 1200));
    }

    @Override
    protected void onActivityResult(int pedido, int resultado, Intent dados) {
        super.onActivityResult(pedido, resultado, dados);
        if (pedido != PEDIDO_SETA || resultado != RESULT_OK || dados == null || dados.getData() == null) return;
        try (InputStream in = getContentResolver().openInputStream(dados.getData());
             OutputStream out = new FileOutputStream(new File(getFilesDir(), "seta_skin.png"))) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            prefs.edit().putBoolean("seta_skin_ativa", true).apply();
            aviso("Seta importada");
        } catch (Exception e) {
            aviso("Não consegui usar essa imagem");
        }
    }

    // ------------------------------------------------------------------
    // Limpeza
    // ------------------------------------------------------------------
    private boolean protegido(String p) {
        for (String x : PROTEGIDOS) {
            if (x.equals(p)) return true;
        }
        return false;
    }

    private void paginaLimpeza() {
        titulo("Limpeza", "Só trabalha quando você toca num botão.");
        LinearLayout c = cartao("Memória");
        TextView ram = Estilo.texto(this, "Lendo...", 16, Estilo.TEXTO, true);
        c.addView(ram);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
        ram.setText(String.format("%.1f GB de %.1f GB em uso",
                (mi.totalMem - mi.availMem) / 1073741824.0, mi.totalMem / 1073741824.0));
        botoes(c, botao("Limpar RAM", true, () -> rodar("am kill-all", s -> {
                    aviso("RAM limpa");
                    redesenhar();
                })),
                botao("Limpar cache", false, () -> rodar("pm trim-caches 999G", s -> aviso("Cache limpo"))));

        c = cartao("Apps");
        Set<String> suspensos = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
        List<App> visiveis = new ArrayList<>();
        for (App a : apps) {
            if (!protegido(a.pacote) && (mostrarTodos || a.baixado || suspensos.contains(a.pacote))) visiveis.add(a);
        }
        c.addView(nota("Toque para marcar. " + escolhidos.size() + " marcado(s)."));
        botoes(c, botao("Marcar todos", false, () -> {
                    boolean tudo = true;
                    for (App a : visiveis) tudo &= escolhidos.contains(a.pacote);
                    for (App a : visiveis) {
                        if (tudo) escolhidos.remove(a.pacote);
                        else escolhidos.add(a.pacote);
                    }
                    redesenhar();
                }),
                botao("Ver em uso", false, this::verEmUso),
                botao("Forçar parada", true, () -> acaoApps("am force-stop", null)),
                botao("Forçar parada de todos", false, () -> {
                    StringBuilder s = new StringBuilder();
                    for (App a : apps) {
                        if (a.baixado && !protegido(a.pacote)) s.append("am force-stop ").append(a.pacote).append("; ");
                    }
                    rodar(s.toString(), r -> aviso("Apps parados"));
                }),
                botao("Suspender", false, () -> acaoApps("pm suspend --user 0", true)),
                botao("Reativar", false, () -> acaoApps("pm unsuspend --user 0", false)));
        interruptor(c, "Mostrar também apps do aparelho", "Cuidado ao suspender",
                mostrarTodos, on -> {
                    mostrarTodos = on;
                    redesenhar();
                });
        for (App a : visiveis) {
            String sit = suspensos.contains(a.pacote) ? "Suspenso"
                    : rodando.contains(a.pacote) ? "Em uso agora" : null;
            c.addView(linhaApp(a, sit, escolhidos.contains(a.pacote), () -> {
                if (!escolhidos.remove(a.pacote)) escolhidos.add(a.pacote);
                redesenhar();
            }), margens(8));
        }
    }

    private void verEmUso() {
        rodar("ps -A -o NAME", s -> {
            rodando.clear();
            for (String l : s.split("\n")) rodando.add(l.trim().split(":")[0]);
            redesenhar();
        });
    }

    private void acaoApps(String comando, Boolean suspender) {
        List<String> alvo = new ArrayList<>();
        for (String p : escolhidos) {
            if (!protegido(p)) alvo.add(p);
        }
        if (alvo.isEmpty()) {
            aviso("Marque os apps primeiro");
            return;
        }
        StringBuilder s = new StringBuilder();
        for (String p : alvo) s.append(comando).append(' ').append(p).append("; ");
        rodar(s.toString(), r -> {
            if (suspender != null) {
                Set<String> x = new HashSet<>(prefs.getStringSet("susp_ativos", new HashSet<>()));
                if (suspender) x.addAll(alvo);
                else x.removeAll(alvo);
                gravarConjunto("susp_ativos", x);
            }
            aviso("Pronto");
            redesenhar();
        });
    }

    // ------------------------------------------------------------------
    // Ajustes
    // ------------------------------------------------------------------
    private void paginaAjustes() {
        titulo("Ajustes", "Aparência e volta ao original.");
        LinearLayout c = cartao("Aparência");
        interruptor(c, "Fundo animado", "Para sozinho quando você sai do app",
                prefs.getBoolean("fundo_animado", true), on -> {
                    prefs.edit().putBoolean("fundo_animado", on).apply();
                    fundo.andar(on);
                });

        c = cartao("Voltar ao original");
        c.addView(nota("Desliga tudo que o EduSense mudou no celular."));
        botoes(c, botao("Restaurar tudo", true, () -> new AlertDialog.Builder(this)
                .setMessage("Voltar tudo ao normal?")
                .setPositiveButton("Sim", (d, w) -> restaurarTudo())
                .setNegativeButton("Não", null)
                .show()));

        c = cartao("Último resultado");
        TextView r = Estilo.texto(this, ultimoResultado, 12, Estilo.SUB, false);
        r.setTypeface(Typeface.MONOSPACE);
        r.setTextIsSelectable(true);
        c.addView(r);
    }

    private void restaurarTudo() {
        if (!Nucleo.pronto()) return;
        StringBuilder c = new StringBuilder();
        // só desfaz o que o app realmente mudou
        if (prefs.getBoolean("anim_off", false)) animacoes(false);
        if (prefs.getBoolean("dnd", false)) naoPerturbe(false);
        if (prefs.getBoolean("busca_off", false)) busca(false);
        if (prefs.getBoolean("modo_jogo", false)) modoJogo(false);
        if (prefs.getBoolean("bateria", false)) bateria(false);
        if (prefs.contains("atraso")) c.append("settings delete secure long_press_timeout; ");
        if (prefs.contains("ponteiro")) c.append("settings put system pointer_speed 0; ");
        if (prefs.contains("hz_escolhido")) {
            c.append("settings put secure refresh_rate_mode ").append(prefs.getString("modo_original", "0"))
                    .append("; settings delete system peak_refresh_rate; settings delete system min_refresh_rate; ");
        }
        if (prefs.contains("dpi_original")) c.append(prefs.getString("dpi_original", "")).append("; ");
        if (prefs.getBoolean("res_geral", false)) c.append("wm size reset; ");
        for (String p : prefs.getStringSet("reduzidos", new HashSet<>())) c.append("am compat reset-all ").append(p).append("; ");
        for (String p : prefs.getStringSet("susp_ativos", new HashSet<>())) c.append("pm unsuspend --user 0 ").append(p).append("; ");
        prefs.edit().remove("booster").remove("atraso").remove("ponteiro").remove("hz_escolhido")
                .remove("modo_original").remove("dpi_original").remove("reduzidos").remove("susp_ativos").remove("res_geral")
                .putBoolean("fps_on", false).putBoolean("temp_on", false).apply();
        stopService(new Intent(this, FpsService.class));
        rodar(c.toString(), s -> {
            aviso("Tudo voltou ao original");
            redesenhar();
        });
    }
}
