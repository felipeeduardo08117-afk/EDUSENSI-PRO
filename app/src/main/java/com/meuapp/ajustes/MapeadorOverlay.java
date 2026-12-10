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

// Mouse Pro: janela flutuante sobre o jogo.
// - Menu com o ícone E (arrastável). Toque nele para abrir as opções.
// - Teclas virtuais: bolinhas sobre a tela, uma por tecla mapeada.
//   Em "Editar posições" elas podem ser arrastadas; toque para trocar o modo; segure para apagar.
// - Perfil por jogo: salvo e carregado automaticamente ao abrir o jogo com o mapeador.
public class MapeadorOverlay {

    private static final int TAM = 52;
    private static final int BASE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

    private final MapeadorService servico;
    private final String pacote;
    private final WindowManager janelas;
    private final SharedPreferences prefs;
    private final Handler tela = new Handler(Looper.getMainLooper());
    private final float densidade;
    private final int telaLarg, telaAlt;

    private FrameLayout camada;
    private WindowManager.LayoutParams camadaPar;
    private LinearLayout menuRaiz;
    private WindowManager.LayoutParams menuPar;
    private LinearLayout painel;
    private boolean editando = false;
    private boolean mostrando = false;
    boolean aguardandoTecla = false;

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
        carregarPerfil();

        camada = new FrameLayout(servico);
        camadaPar = parametros(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        janelas.addView(camada, camadaPar);
        redesenharBolhas();

        menuRaiz = new LinearLayout(servico);
        menuRaiz.setOrientation(LinearLayout.VERTICAL);
        menuRaiz.addView(criarBotaoMenu());
        painel = criarPainel();
        menuRaiz.addView(painel);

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
            // a janela já tinha sido removida pelo sistema
        }
    }

    private WindowManager.LayoutParams parametros(int w, int h, int flags) {
        return new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
    }

    // ---------- Menu flutuante ----------

    private TextView criarBotaoMenu() {
        TextView t = new TextView(servico);
        t.setText("E");
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(null, Typeface.BOLD);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFFF3B3B, 0xFFB00020});
        g.setShape(GradientDrawable.OVAL);
        t.setBackground(g);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(56)));
        t.setOnTouchListener(new View.OnTouchListener() {
            private float x0, y0;
            private int px0, py0;
            private boolean moveu;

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
                        menuPar.x = px0 + (int) dx;
                        menuPar.y = py0 + (int) dy;
                        janelas.updateViewLayout(menuRaiz, menuPar);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moveu) {
                            painel.setVisibility(painel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                        }
                        return true;
                }
                return false;
            }
        });
        return t;
    }

    private LinearLayout criarPainel() {
        LinearLayout p = new LinearLayout(servico);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xF01C1C26);
        g.setCornerRadius(dp(16));
        g.setStroke(dp(1), 0xFF2E2E3C);
        p.setBackground(g);
        p.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpPainel = new LinearLayout.LayoutParams(dp(220), -2);
        p.setLayoutParams(lpPainel);
        p.addView(botao("Adicionar tecla", () -> {
            aguardandoTecla = true;
            toast("Aperte a tecla que quer colocar.");
        }));
        p.addView(botao("Editar posições", this::alternarEdicao));
        p.addView(botao("Salvar perfil", this::salvarPerfil));
        p.addView(botao("Ligar/desligar FPS", this::alternarFps));
        p.addView(botao("Fechar mapeador", () -> servico.fecharOverlay()));
        return p;
    }

    private TextView botao(String texto, Runnable acao) {
        TextView t = new TextView(servico);
        t.setText(texto);
        t.setTextColor(Color.WHITE);
        t.setTextSize(14);
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF2D2D3D);
        g.setCornerRadius(dp(10));
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(4));
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> acao.run());
        return t;
    }

    // ---------- Edição e teclas ----------

    private void alternarEdicao() {
        editando = !editando;
        camadaPar.flags = BASE | (editando ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        janelas.updateViewLayout(camada, camadaPar);
        toast(editando
                ? "Arraste as teclas. Toque para trocar o modo; segure para apagar."
                : "Posições travadas.");
    }

    // Chamado pelo serviço quando você aperta uma tecla depois de "Adicionar tecla"
    void tecla(int codigo) {
        aguardandoTecla = false;
        String chave = MapeadorService.PREFIXO + codigo;
        if (prefs.getString(chave, null) != null) {
            toast("Essa tecla já está no mapa. Arraste a bolinha dela.");
            return;
        }
        prefs.edit().putString(chave, "tap|" + (telaLarg / 2) + "|" + (telaAlt / 2) + "|0|60|0|").apply();
        redesenharBolhas();
        if (!editando) alternarEdicao();
    }

    private void redesenharBolhas() {
        camada.removeAllViews();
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
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(TAM), dp(TAM));
            lp.leftMargin = (int) c.x - dp(TAM) / 2;
            lp.topMargin = (int) c.y - dp(TAM) / 2;
            camada.addView(criarBolha(codigo, c), lp);
        }
    }

    private View criarBolha(int codigo, MapeadorService.Config c) {
        TextView t = new TextView(servico);
        t.setText(KeyEvent.keyCodeToString(codigo).replace("KEYCODE_", ""));
        t.setTextColor(Color.WHITE);
        t.setTextSize(11);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(null, Typeface.BOLD);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        int cor = c.modo.equals("hold") ? 0xCC8B5CF6 : c.modo.equals("macro") ? 0xCC3A3A4A : 0xCCFF1A1A;
        g.setColor(cor);
        g.setStroke(dp(2), 0xFFFFFFFF);
        t.setBackground(g);
        t.setOnTouchListener(new ToqueBolha(codigo));
        return t;
    }

    // Toque na bolinha: arrastar move, toque rápido troca o modo, segurar apaga.
    private class ToqueBolha implements View.OnTouchListener {
        private final int codigo;
        private float x0, y0;
        private int m0x, m0y;
        private boolean moveu, longo;
        private final Runnable segurar;

        ToqueBolha(int cod) {
            this.codigo = cod;
            this.segurar = () -> {
                if (!moveu) {
                    longo = true;
                    apagarTecla(cod);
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
                    if (moveu) {
                        salvarPosicao(codigo, lp.leftMargin + dp(TAM) / 2, lp.topMargin + dp(TAM) / 2);
                    } else {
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

    // ---------- Perfil por jogo ----------

    private void salvarPerfil() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (e.getKey().startsWith(MapeadorService.PREFIXO)) {
                sb.append(e.getKey()).append("=").append(e.getValue()).append("\n");
            }
        }
        prefs.edit().putString("perfil_" + pacote, sb.toString()).apply();
        toast("Perfil salvo para este jogo.");
    }

    // Ao abrir o jogo com o mapeador, aplica o perfil salvo dele (se existir)
    private void carregarPerfil() {
        String perfil = prefs.getString("perfil_" + pacote, null);
        if (perfil == null) return;
        SharedPreferences.Editor ed = prefs.edit();
        for (String k : prefs.getAll().keySet()) {
            if (k.startsWith(MapeadorService.PREFIXO)) ed.remove(k);
        }
        for (String linha : perfil.split("\n")) {
            String[] p = linha.split("=", 2);
            if (p.length == 2) ed.putString(p[0], p[1]);
        }
        ed.apply();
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
    }

    private void toast(String s) {
        Toast.makeText(servico, s, Toast.LENGTH_SHORT).show();
    }
}
