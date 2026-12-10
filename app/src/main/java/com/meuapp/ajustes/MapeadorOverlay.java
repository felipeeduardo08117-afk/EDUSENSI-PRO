package com.meuapp.ajustes;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Map;

// Mouse Pro: central flutuante sobre o jogo.
// - Botão E arrastável que abre a central.
// - Central: Editar HUD (teclas, joystick, sensibilidade, modo de edição, salvar, perfis 1-3) e contador de FPS.
// - Bolinhas de tecla e o joystick (WASD) ficam sobre a tela; em modo de edição podem ser arrastados.
// - Segurar uma bolinha abre o painel dela: trocar tecla, trocar modo ou apagar.
public class MapeadorOverlay {

    private static final int TAM = 52;        // bolinha de tecla (dp)
    private static final int TAM_JOY = 120;   // joystick (dp)
    private static final int BASE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;

    // Sensibilidade (valores salvos em prefs e dentro de cada perfil)
    static final String[] CHAVES_SENS = {"sens_x", "sens_y", "sens_acc"};
    static final String[] TITULOS_SENS = {"Sensibilidade X", "Sensibilidade Y", "Aceleração do mouse"};
    static final int[] MIN_SENS = {10, 10, 0};
    static final int[] MAX_SENS = {300, 300, 100};
    static final int[] PASSO_SENS = {5, 5, 5};
    static final int[] PADRAO_SENS = {100, 100, 0};

    private final MapeadorService servico;
    private final String pacote;
    private final WindowManager janelas;
    private final SharedPreferences prefs;
    private final Handler tela = new Handler(Looper.getMainLooper());
    private final float densidade;
    private final int telaLarg, telaAlt;

    private FrameLayout camada;
    private WindowManager.LayoutParams camadaPar;
    private WindowManager.LayoutParams menuPar;
    private LinearLayout menuRaiz, cartao, paginaPrincipal, paginaHud, paginaPerfil, paginaSensi, paginaTecla;
    private View botaoE;
    private TextView txtFps, txtEdicao, txtTecla;
    private final LinearLayout[] perfilTiles = new LinearLayout[3];
    private final TextView[] valoresSens = new TextView[3];
    private boolean editando = false;
    private boolean mostrando = false;
    boolean aguardandoTecla = false;
    private int perfilAtivo = 1;
    private int teclaSel = -1;     // tecla cujo painel está aberto
    private int trocandoDe = -1;   // tecla que está sendo trocada por outra

    MapeadorOverlay(MapeadorService servico, String pacote) {
        this.servico = servico;
        this.pacote = pacote;
        this.janelas = (WindowManager) servico.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = servico.getSharedPreferences("config", Context.MODE_PRIVATE);
        DisplayMetrics dm = servico.getResources().getDisplayMetrics();
        this.densidade = dm.density;
        this.telaLarg = dm.widthPixels;
        this.telaAlt = dm.heightPixels;
    }

    private int dp(int v) {
        return (int) (v * densidade);
    }

    void mostrar() {
        if (mostrando) return;
        mostrando = true;
        perfilAtivo = prefs.getInt("perfil_ativo_" + pacote, 1);
        aplicarPerfil(perfilAtivo);

        camada = new FrameLayout(servico);
        camadaPar = parametros(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        camadaPar.gravity = Gravity.TOP | Gravity.START;
        janelas.addView(camada, camadaPar);
        redesenharBolhas();

        menuRaiz = new LinearLayout(servico);
        menuRaiz.setOrientation(LinearLayout.VERTICAL);
        botaoE = criarBotaoE();
        cartao = criarCartao();
        cartao.setVisibility(View.GONE);
        menuRaiz.addView(botaoE);
        menuRaiz.addView(cartao);

        menuPar = parametros(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, BASE);
        menuPar.gravity = Gravity.TOP | Gravity.START;
        menuPar.x = dp(12);
        menuPar.y = dp(140);
        janelas.addView(menuRaiz, menuPar);
    }

    void remover() {
        if (!mostrando) return;
        mostrando = false;
        try {
            if (camada != null) janelas.removeView(camada);
            if (menuRaiz != null) janelas.removeView(menuRaiz);
        } catch (IllegalArgumentException jaRemovida) {
            // a janela já foi removida pelo sistema
        }
    }

    private WindowManager.LayoutParams parametros(int w, int h, int flags) {
        return new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
    }

    private void atualizarMenu() {
        janelas.updateViewLayout(menuRaiz, menuPar);
    }

    // Arrastar a janela do menu; se não moveu, executa aoToque
    private class Arrasto implements View.OnTouchListener {
        private final Runnable aoToque;
        private float x0, y0;
        private int px0, py0;
        private boolean moveu;

        Arrasto(Runnable aoToque) {
            this.aoToque = aoToque;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    px0 = menuPar.x;
                    py0 = menuPar.y;
                    moveu = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moveu = true;
                    if (moveu) {
                        menuPar.x = px0 + (int) dx;
                        menuPar.y = py0 + (int) dy;
                        atualizarMenu();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moveu && aoToque != null) aoToque.run();
                    return true;
            }
            return false;
        }
    }

    // ---------- Botão E e cartão da central ----------

    private View criarBotaoE() {
        TextView t = texto("E", 20, Color.WHITE, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFFF3B3B, 0xFFB00020});
        g.setShape(GradientDrawable.OVAL);
        t.setBackground(g);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(56)));
        t.setOnTouchListener(new Arrasto(() -> abrirCartao(true)));
        return t;
    }

    private void abrirCartao(boolean abrir) {
        botaoE.setVisibility(abrir ? View.GONE : View.VISIBLE);
        cartao.setVisibility(abrir ? View.VISIBLE : View.GONE);
        if (abrir) mostrarPagina(paginaPrincipal);
        atualizarMenu();
    }

    private LinearLayout criarCartao() {
        LinearLayout c = new LinearLayout(servico);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(12), dp(10), dp(12), dp(12));
        GradientDrawable fundo = new GradientDrawable();
        fundo.setColor(0xF2141420);
        fundo.setCornerRadius(dp(18));
        fundo.setStroke(dp(1), 0xFF2E2E3C);
        c.setBackground(fundo);
        c.setLayoutParams(new LinearLayout.LayoutParams(dp(264), -2));

        // Cabeçalho: arrastável pelo título
        LinearLayout cabecalho = new LinearLayout(servico);
        cabecalho.setOrientation(LinearLayout.HORIZONTAL);
        cabecalho.setGravity(Gravity.CENTER_VERTICAL);
        cabecalho.setPadding(dp(2), dp(2), dp(2), dp(10));
        TextView marca = texto("E", 15, Color.WHITE, Typeface.BOLD);
        marca.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFFF3B3B, 0xFFB00020});
        g.setShape(GradientDrawable.OVAL);
        marca.setBackground(g);
        LinearLayout textos = new LinearLayout(servico);
        textos.setOrientation(LinearLayout.VERTICAL);
        textos.addView(texto("Mouse Pro", 16, Color.WHITE, Typeface.BOLD));
        textos.addView(texto("Central do HUD", 11, 0xFF8A8A99, Typeface.NORMAL));
        TextView fechar = texto("×", 22, 0xFF8A8A99, Typeface.NORMAL);
        fechar.setPadding(dp(10), 0, dp(4), 0);
        fechar.setOnClickListener(v -> abrirCartao(false));
        cabecalho.addView(marca, new LinearLayout.LayoutParams(dp(32), dp(32)));
        LinearLayout.LayoutParams lpTextos = new LinearLayout.LayoutParams(0, -2, 1f);
        lpTextos.leftMargin = dp(10);
        cabecalho.addView(textos, lpTextos);
        cabecalho.addView(fechar);
        cabecalho.setOnTouchListener(new Arrasto(null));
        c.addView(cabecalho);

        // Página principal
        paginaPrincipal = pagina();
        paginaPrincipal.addView(tile("Editar HUD", "Teclas, joystick, perfis", () -> mostrarPagina(paginaHud)));
        LinearLayout fpsTile = tile("Contador de FPS", "", this::alternarFps);
        txtFps = (TextView) fpsTile.getChildAt(1);
        paginaPrincipal.addView(fpsTile);
        paginaPrincipal.addView(tile("Fechar mapeador", "Remove a central e as teclas da tela",
                () -> servico.fecharOverlay()));
        c.addView(paginaPrincipal);

        // Página Editar HUD
        paginaHud = pagina();
        paginaHud.addView(voltar("Editar HUD", paginaPrincipal));
        paginaHud.addView(tile("Adicionar teclas", "Aperte a tecla que quer colocar", () -> {
            trocandoDe = -1;
            aguardandoTecla = true;
            toast("Aperte a tecla que quer colocar.");
        }));
        paginaHud.addView(tile("Adicionar joystick", "Movimento com W A S D", this::adicionarJoystick));
        LinearLayout edicaoTile = tile("Modo de edição", "", this::alternarEdicao);
        txtEdicao = (TextView) edicaoTile.getChildAt(1);
        paginaHud.addView(edicaoTile);
        paginaHud.addView(tile("Sensibilidade", "X, Y e aceleração do mouse", () -> mostrarPagina(paginaSensi)));
        paginaHud.addView(tile("Salvar", "Guarda o HUD no perfil em uso", this::salvarPerfilAtivo));
        paginaHud.addView(tile("Ver perfil", "Perfis 1, 2 e 3", () -> mostrarPagina(paginaPerfil)));
        paginaHud.setVisibility(View.GONE);
        c.addView(paginaHud);

        // Página de perfis
        paginaPerfil = pagina();
        paginaPerfil.addView(voltar("Perfis", paginaHud));
        for (int n = 1; n <= 3; n++) {
            final int numero = n;
            LinearLayout pt = tile("Perfil " + n, "", () -> carregarSlot(numero));
            pt.setOnLongClickListener(v -> {
                salvarSlot(numero);
                return true;
            });
            perfilTiles[n - 1] = pt;
            paginaPerfil.addView(pt);
        }
        paginaPerfil.addView(texto("Toque para carregar. Segure para salvar o HUD atual nesse perfil.",
                11, 0xFF8A8A99, Typeface.NORMAL));
        paginaPerfil.setVisibility(View.GONE);
        c.addView(paginaPerfil);

        // Página de sensibilidade
        paginaSensi = pagina();
        paginaSensi.addView(voltar("Sensibilidade", paginaHud));
        for (int i = 0; i < 3; i++) paginaSensi.addView(linhaSens(i));
        paginaSensi.addView(texto("Os valores ficam salvos em cada perfil.", 11, 0xFF8A8A99, Typeface.NORMAL));
        paginaSensi.setVisibility(View.GONE);
        c.addView(paginaSensi);

        // Painel de uma tecla: trocar tecla, trocar modo, apagar
        paginaTecla = pagina();
        paginaTecla.addView(voltar("Tecla", paginaHud));
        txtTecla = texto("", 13, 0xFFFF1A1A, Typeface.BOLD);
        txtTecla.setPadding(0, 0, 0, dp(6));
        paginaTecla.addView(txtTecla);
        paginaTecla.addView(tile("Trocar tecla", "Aperte a nova tecla no jogo", this::iniciarTroca));
        paginaTecla.addView(tile("Trocar modo", "Toque rápido, segurar ou macro", () -> {
            if (teclaSel == -1) return;
            trocarModo(teclaSel);
            redesenharBolhas();
            atualizarTxtTecla();
        }));
        paginaTecla.addView(tile("Apagar tecla", "Remove a bolinha do HUD", () -> {
            if (teclaSel == -1) return;
            apagarTecla(teclaSel);
            mostrarPagina(paginaHud);
        }));
        paginaTecla.setVisibility(View.GONE);
        c.addView(paginaTecla);
        return c;
    }

    private LinearLayout pagina() {
        LinearLayout p = new LinearLayout(servico);
        p.setOrientation(LinearLayout.VERTICAL);
        return p;
    }

    private void mostrarPagina(LinearLayout p) {
        paginaPrincipal.setVisibility(p == paginaPrincipal ? View.VISIBLE : View.GONE);
        paginaHud.setVisibility(p == paginaHud ? View.VISIBLE : View.GONE);
        paginaPerfil.setVisibility(p == paginaPerfil ? View.VISIBLE : View.GONE);
        paginaSensi.setVisibility(p == paginaSensi ? View.VISIBLE : View.GONE);
        paginaTecla.setVisibility(p == paginaTecla ? View.VISIBLE : View.GONE);
        if (p == paginaPrincipal) atualizarTxtFps();
        if (p == paginaHud) atualizarTxtEdicao();
        if (p == paginaPerfil) atualizarPerfis();
        if (p == paginaSensi) atualizarSens();
        if (p == paginaTecla) atualizarTxtTecla();
        atualizarMenu();
    }

    private LinearLayout voltar(String titulo, LinearLayout destino) {
        LinearLayout linha = new LinearLayout(servico);
        linha.setOrientation(LinearLayout.HORIZONTAL);
        linha.setGravity(Gravity.CENTER_VERTICAL);
        linha.setPadding(0, 0, 0, dp(6));
        TextView seta = texto("‹ Voltar", 13, 0xFFFF1A1A, Typeface.BOLD);
        seta.setPadding(0, dp(4), dp(12), dp(4));
        seta.setOnClickListener(v -> mostrarPagina(destino));
        linha.addView(seta);
        linha.addView(texto(titulo, 15, Color.WHITE, Typeface.BOLD));
        return linha;
    }

    private GradientDrawable fundoTile() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1F1F2B);
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), 0xFF2E2E3C);
        return g;
    }

    // Botão de opção: título em cima e subtítulo embaixo
    private LinearLayout tile(String titulo, String sub, Runnable acao) {
        LinearLayout t = new LinearLayout(servico);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        t.setBackground(fundoTile());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        t.setLayoutParams(lp);
        t.addView(texto(titulo, 14, Color.WHITE, Typeface.BOLD));
        t.addView(texto(sub, 11, 0xFF8A8A99, Typeface.NORMAL));
        if (acao != null) t.setOnClickListener(v -> acao.run());
        return t;
    }

    // Linha de ajuste: nome, menos, valor, mais
    private LinearLayout linhaSens(int i) {
        LinearLayout linha = new LinearLayout(servico);
        linha.setOrientation(LinearLayout.HORIZONTAL);
        linha.setGravity(Gravity.CENTER_VERTICAL);
        linha.setPadding(dp(12), dp(8), dp(8), dp(8));
        linha.setBackground(fundoTile());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        linha.setLayoutParams(lp);

        linha.addView(texto(TITULOS_SENS[i], 13, Color.WHITE, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView menos = botaoAjuste("-");
        TextView val = texto("", 14, 0xFFFF1A1A, Typeface.BOLD);
        val.setGravity(Gravity.CENTER);
        val.setMinWidth(dp(48));
        TextView mais = botaoAjuste("+");
        menos.setOnClickListener(v -> ajustarSens(i, -PASSO_SENS[i]));
        mais.setOnClickListener(v -> ajustarSens(i, PASSO_SENS[i]));
        linha.addView(menos);
        linha.addView(val);
        linha.addView(mais);
        valoresSens[i] = val;
        return linha;
    }

    private TextView botaoAjuste(String s) {
        TextView t = texto(s, 18, Color.WHITE, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, 0);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xFF2A2A3A);
        t.setBackground(g);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        return t;
    }

    private int lerSens(int i) {
        return prefs.getInt(CHAVES_SENS[i], PADRAO_SENS[i]);
    }

    private void ajustarSens(int i, int delta) {
        int v = Math.max(MIN_SENS[i], Math.min(MAX_SENS[i], lerSens(i) + delta));
        prefs.edit().putInt(CHAVES_SENS[i], v).apply();
        valoresSens[i].setText(String.valueOf(v));
    }

    private void atualizarSens() {
        for (int i = 0; i < 3; i++) {
            if (valoresSens[i] != null) valoresSens[i].setText(String.valueOf(lerSens(i)));
        }
    }

    private TextView texto(String s, int tamanho, int cor, int estilo) {
        TextView t = new TextView(servico);
        t.setText(s);
        t.setTextColor(cor);
        t.setTextSize(tamanho);
        t.setTypeface(null, estilo);
        return t;
    }

    private void atualizarTxtFps() {
        if (txtFps != null) {
            txtFps.setText(FpsService.ligado ? "Ligado. Toque para desligar." : "Desligado. Toque para ligar.");
        }
    }

    private void atualizarTxtEdicao() {
        if (txtEdicao != null) {
            txtEdicao.setText(editando ? "Ligado. Arraste as teclas e o joystick." : "Desligado. Toque para mover.");
        }
    }

    private void atualizarTxtTecla() {
        if (txtTecla == null) return;
        if (teclaSel == -1) {
            txtTecla.setText("");
            return;
        }
        MapeadorService.Config c = lerTecla(teclaSel);
        String modo = c == null ? "" : c.modo.equals("hold") ? "segurar"
                : c.modo.equals("macro") ? "macro" : "toque rápido";
        txtTecla.setText("Tecla " + nomeTecla(teclaSel) + " • " + modo);
    }

    // ---------- Edição, teclas e joystick ----------

    private void alternarEdicao() {
        editando = !editando;
        camadaPar.flags = BASE | (editando ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        janelas.updateViewLayout(camada, camadaPar);
        atualizarTxtEdicao();
        toast(editando
                ? "Arraste as teclas. Toque para trocar o modo; segure para editar a tecla."
                : "Posições travadas.");
    }

    // Abre o painel da tecla (chamado ao segurar a bolinha)
    private void abrirTecla(int codigo) {
        teclaSel = codigo;
        abrirCartao(true);
        mostrarPagina(paginaTecla);
    }

    // Próxima tecla apertada no jogo vira a nova tecla da bolinha selecionada
    private void iniciarTroca() {
        if (teclaSel == -1) return;
        trocandoDe = teclaSel;
        aguardandoTecla = true;
        abrirCartao(false);
        toast("Aperte a nova tecla para trocar " + nomeTecla(teclaSel) + ".");
    }

    // Chamado pelo serviço quando você aperta uma tecla enquanto aguardandoTecla
    void tecla(int codigo) {
        aguardandoTecla = false;
        String chave = MapeadorService.PREFIXO + codigo;

        if (trocandoDe != -1) {
            int antiga = trocandoDe;
            trocandoDe = -1;
            if (antiga == codigo) {
                toast("Mesma tecla. Nada mudou.");
                return;
            }
            if (prefs.getString(chave, null) != null) {
                toast("A tecla " + nomeTecla(codigo) + " já está no HUD. Apague ela antes.");
                return;
            }
            String valor = prefs.getString(MapeadorService.PREFIXO + antiga, null);
            if (valor == null) return;
            prefs.edit().remove(MapeadorService.PREFIXO + antiga).putString(chave, valor).apply();
            teclaSel = codigo;
            redesenharBolhas();
            toast("Tecla trocada para " + nomeTecla(codigo) + ".");
            return;
        }

        if (prefs.getString(chave, null) != null) {
            toast("Essa tecla já está no HUD. Arraste a bolinha dela.");
            return;
        }
        prefs.edit().putString(chave, "tap|" + (telaLarg / 2) + "|" + (telaAlt / 2) + "|0|60|0|").apply();
        redesenharBolhas();
        if (!editando) alternarEdicao();
    }

    private void adicionarJoystick() {
        if (prefs.getString("joy", null) != null) {
            toast("Já existe um joystick. Arraste ele na tela.");
            return;
        }
        prefs.edit().putString("joy", (telaLarg / 4) + "|" + (telaAlt * 3 / 4) + "|" + dp(60)).apply();
        redesenharBolhas();
        if (!editando) alternarEdicao();
    }

    private void redesenharBolhas() {
        camada.removeAllViews();
        String joy = prefs.getString("joy", null);
        if (joy != null) {
            String[] p = joy.split("\\|");
            if (p.length == 3) {
                try {
                    float x = Float.parseFloat(p[0]), y = Float.parseFloat(p[1]);
                    int tam = dp(TAM_JOY);
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(tam, tam);
                    lp.leftMargin = (int) x - tam / 2;
                    lp.topMargin = (int) y - tam / 2;
                    camada.addView(criarJoy(), lp);
                } catch (NumberFormatException erro) {
                    // joystick com valor inválido: não desenha
                }
            }
        }
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (!e.getKey().startsWith(MapeadorService.PREFIXO)) continue;
            int codigo;
            try {
                codigo = Integer.parseInt(e.getKey().substring(MapeadorService.PREFIXO.length()));
            } catch (NumberFormatException erro) {
                continue;
            }
            MapeadorService.Config c = MapeadorService.Config.ler(String.valueOf(e.getValue()));
            if (c == null) continue;
            int tam = dp(TAM);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(tam, tam);
            lp.leftMargin = (int) c.x - tam / 2;
            lp.topMargin = (int) c.y - tam / 2;
            camada.addView(criarBolha(codigo, c), lp);
        }
    }

    private View criarJoy() {
        TextView t = texto("WASD", 12, 0xCCFFFFFF, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x26FF1A1A);
        g.setStroke(dp(3), 0xCCFF1A1A);
        t.setBackground(g);
        t.setOnTouchListener(new ToqueBolha(-1, TAM_JOY));
        return t;
    }

    private View criarBolha(int codigo, MapeadorService.Config c) {
        TextView t = texto(nomeTecla(codigo), 11, Color.WHITE, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        int cor = c.modo.equals("hold") ? 0xCC8B5CF6 : c.modo.equals("macro") ? 0xCC3A3A4A : 0xCCFF1A1A;
        g.setColor(cor);
        g.setStroke(dp(2), 0xFFFFFFFF);
        t.setBackground(g);
        t.setOnTouchListener(new ToqueBolha(codigo, TAM));
        return t;
    }

    private String nomeTecla(int codigo) {
        return KeyEvent.keyCodeToString(codigo).replace("KEYCODE_", "");
    }

    // Toque na bolinha (ou no joystick, com codigo -1): arrastar move; toque rápido troca o modo;
    // segurar abre o painel da tecla (ou apaga o joystick).
    private class ToqueBolha implements View.OnTouchListener {
        private final int codigo;
        private final int tamanhoDp;
        private float x0, y0;
        private int m0x, m0y;
        private boolean moveu, longo;
        private final Runnable segurar;

        ToqueBolha(int cod, int tamanhoDp) {
            this.codigo = cod;
            this.tamanhoDp = tamanhoDp;
            this.segurar = () -> {
                if (!moveu) {
                    longo = true;
                    if (cod == -1) apagarJoy();
                    else abrirTecla(cod);
                }
            };
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            if (!editando) return false;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    m0x = lp.leftMargin;
                    m0y = lp.topMargin;
                    moveu = false;
                    longo = false;
                    tela.postDelayed(segurar, 600);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                        moveu = true;
                        tela.removeCallbacks(segurar);
                    }
                    if (moveu) {
                        lp.leftMargin = m0x + (int) dx;
                        lp.topMargin = m0y + (int) dy;
                        v.setLayoutParams(lp);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    tela.removeCallbacks(segurar);
                    if (longo) return true;
                    int cx = lp.leftMargin + dp(tamanhoDp) / 2;
                    int cy = lp.topMargin + dp(tamanhoDp) / 2;
                    if (moveu) {
                        if (codigo == -1) salvarJoy(cx, cy);
                        else salvarPosicao(codigo, cx, cy);
                    } else if (codigo != -1) {
                        trocarModo(codigo);
                        redesenharBolhas();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    tela.removeCallbacks(segurar);
                    return true;
            }
            return false;
        }
    }

    private MapeadorService.Config lerTecla(int codigo) {
        return MapeadorService.Config.ler(prefs.getString(MapeadorService.PREFIXO + codigo, null));
    }

    private void gravarTecla(int codigo, MapeadorService.Config c) {
        prefs.edit().putString(MapeadorService.PREFIXO + codigo,
                c.modo + "|" + c.x + "|" + c.y + "|" + c.atraso + "|" + c.duracao + "|" + c.depois + "|" + c.passos)
                .apply();
    }

    private void salvarPosicao(int codigo, int x, int y) {
        MapeadorService.Config c = lerTecla(codigo);
        if (c == null) return;
        c.x = x;
        c.y = y;
        gravarTecla(codigo, c);
    }

    private void salvarJoy(int x, int y) {
        String atual = prefs.getString("joy", null);
        String raio = String.valueOf(dp(60));
        if (atual != null) {
            String[] p = atual.split("\\|");
            if (p.length == 3) raio = p[2];
        }
        prefs.edit().putString("joy", x + "|" + y + "|" + raio).apply();
    }

    private void apagarJoy() {
        prefs.edit().remove("joy").apply();
        redesenharBolhas();
        toast("Joystick removido.");
    }

    // Troca tap -> hold -> macro -> tap. Macro começa com um passo no mesmo ponto.
    private void trocarModo(int codigo) {
        MapeadorService.Config c = lerTecla(codigo);
        if (c == null) return;
        if (c.modo.equals("tap")) c.modo = "hold";
        else if (c.modo.equals("hold")) c.modo = "macro";
        else c.modo = "tap";
        if (c.modo.equals("macro") && c.passos.isEmpty()) {
            c.passos = (int) c.x + "," + (int) c.y + ",100";
        }
        gravarTecla(codigo, c);
    }

    private void apagarTecla(int codigo) {
        prefs.edit().remove(MapeadorService.PREFIXO + codigo).apply();
        redesenharBolhas();
        toast("Tecla removida.");
    }

    // ---------- Perfis (1, 2 e 3) por jogo ----------

    // Tudo que faz parte do HUD: teclas, joystick e sensibilidade
    private static boolean ehChaveHud(String k) {
        return k.startsWith(MapeadorService.PREFIXO) || k.equals("joy") || k.startsWith("sens_");
    }

    private String chaveSlot(int n) {
        return "perfil_" + pacote + "_" + n;
    }

    private void salvarPerfilAtivo() {
        salvarSlot(perfilAtivo);
    }

    private void salvarSlot(int n) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (ehChaveHud(e.getKey())) {
                sb.append(e.getKey()).append("=").append(e.getValue()).append("\n");
            }
        }
        prefs.edit().putString(chaveSlot(n), sb.toString()).putInt("perfil_ativo_" + pacote, n).apply();
        perfilAtivo = n;
        toast("Perfil " + n + " salvo.");
        atualizarPerfis();
    }

    private void carregarSlot(int n) {
        String dados = prefs.getString(chaveSlot(n), null);
        if (dados == null) {
            toast("Perfil " + n + " está vazio. Segure para salvar nele.");
            return;
        }
        aplicarDados(dados);
        perfilAtivo = n;
        prefs.edit().putInt("perfil_ativo_" + pacote, n).apply();
        redesenharBolhas();
        toast("Perfil " + n + " carregado.");
        atualizarPerfis();
    }

    private void aplicarPerfil(int n) {
        String dados = prefs.getString(chaveSlot(n), null);
        if (dados != null) aplicarDados(dados);
    }

    private void aplicarDados(String dados) {
        SharedPreferences.Editor ed = prefs.edit();
        for (String k : prefs.getAll().keySet()) {
            if (ehChaveHud(k)) ed.remove(k);
        }
        for (String linha : dados.split("\n")) {
            String[] p = linha.split("=", 2);
            if (p.length == 2) {
                if (p[0].startsWith("sens_")) {
                    try {
                        ed.putInt(p[0], Integer.parseInt(p[1]));
                    } catch (NumberFormatException erro) {
                        // valor inválido: usa o padrão
                    }
                } else {
                    ed.putString(p[0], p[1]);
                }
            }
        }
        ed.apply();
    }

    private void atualizarPerfis() {
        for (int n = 1; n <= 3; n++) {
            TextView sub = (TextView) perfilTiles[n - 1].getChildAt(1);
            boolean salvo = prefs.getString(chaveSlot(n), null) != null;
            sub.setText((salvo ? "Salvo" : "Vazio") + (n == perfilAtivo ? " • em uso" : ""));
        }
    }

    // ---------- FPS ----------

    private void alternarFps() {
        if (FpsService.ligado) {
            servico.stopService(new Intent(servico, FpsService.class));
            toast("Contador de FPS desligado.");
        } else {
            servico.startForegroundService(new Intent(servico, FpsService.class));
            toast("Contador de FPS ligado.");
        }
        tela.postDelayed(this::atualizarTxtFps, 500);
    }

    private void toast(String s) {
        Toast.makeText(servico, s, Toast.LENGTH_SHORT).show();
    }
}
