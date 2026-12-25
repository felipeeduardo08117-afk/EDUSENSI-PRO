package com.meuapp.ajustes;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.function.IntConsumer;

// Tudo que aparece por cima do jogo: botões, seta, ícone flutuante e menu de edição.
final class MapeadorOverlay {

    static final int[] CORES_SETA = {0xFFFFFFFF, 0xFFA855F7, 0xFF22D3EE, 0xFF4ADE80, 0xFFFBBF24, 0xFFFF4D6D};

    private final MapeadorService s;
    private final Context c;
    private final WindowManager wm;

    private FrameLayout camada;
    private Seta seta;
    private View captura;
    private TextView icone;
    private LinearLayout painel;
    private WindowManager.LayoutParams camadaPar, setaPar, capturaPar, iconePar, painelPar;

    private boolean editando = false, menuAberto = false, hudEscondido = false, painelNaDireita = true;
    private boolean capturando = false;
    private String pagina = "botoes";
    private Mapa.Botao selecionado;          // botão aberto no editor
    private IntConsumer esperando;           // espera a próxima tecla
    private String esperandoTitulo;
    private float setaX, setaY;

    private static final int BASE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;

    MapeadorOverlay(MapeadorService servico) {
        s = servico;
        c = servico;
        wm = (WindowManager) servico.getSystemService(Context.WINDOW_SERVICE);
    }

    private int dp(float v) {
        return Estilo.dp(c, v);
    }

    private WindowManager.LayoutParams parametros(int w, int h, int flags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        // ocupa a tela toda, inclusive a área do furo/câmera: o toque cai onde o botão está desenhado
        if (Build.VERSION.SDK_INT >= 30) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            p.setFitInsetsTypes(0);
        } else if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return p;
    }

    void mostrar() {
        camada = new FrameLayout(c);
        camadaPar = parametros(-1, -1, BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        wm.addView(camada, camadaPar);

        captura = new View(c) {
            @Override
            public void onWindowFocusChanged(boolean foco) {
                super.onWindowFocusChanged(foco);
                if (foco) pedirCaptura();
            }
        };
        captura.setFocusable(true);
        captura.setFocusableInTouchMode(true);
        captura.setOnCapturedPointerListener((v, e) -> {
            mouse(e);
            return true;
        });
        capturaPar = parametros(1, 1, BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        wm.addView(captura, capturaPar);

        icone = Estilo.texto(c, "E", 18, Estilo.TEXTO, true);
        icone.setGravity(Gravity.CENTER);
        icone.setBackground(Estilo.degrade(c, 22));
        icone.setAlpha(0.6f);
        iconePar = parametros(dp(44), dp(44), BASE);
        iconePar.x = s.prefs.getInt("icone_x", dp(8));
        iconePar.y = s.prefs.getInt("icone_y", dp(90));
        final float[] ini = new float[4];
        final boolean[] andou = new boolean[1];
        icone.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                ini[0] = e.getRawX();
                ini[1] = e.getRawY();
                ini[2] = iconePar.x;
                ini[3] = iconePar.y;
                andou[0] = false;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = e.getRawX() - ini[0], dy = e.getRawY() - ini[1];
                if (Math.abs(dx) + Math.abs(dy) > dp(8)) andou[0] = true;
                if (andou[0]) {
                    iconePar.x = (int) (ini[2] + dx);
                    iconePar.y = (int) (ini[3] + dy);
                    atualizar(icone, iconePar);
                }
            } else if (e.getAction() == MotionEvent.ACTION_UP) {
                if (andou[0]) {
                    s.prefs.edit().putInt("icone_x", iconePar.x).putInt("icone_y", iconePar.y).apply();
                } else {
                    abrirMenu(!menuAberto);
                }
            }
            return true;
        });
        wm.addView(icone, iconePar);
        icone.setVisibility(s.prefs.getBoolean("icone_visivel", true) ? View.VISIBLE : View.GONE);

        seta = new Seta(c);
        setaPar = parametros(-1, -1, BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        wm.addView(seta, setaPar);

        android.graphics.Point t = s.tela();
        setaX = t.x / 2f;
        setaY = t.y / 2f;
        reposicionar();
        atualizarCaptura();
        aviso("EduSense ligado · " + Mapa.nomeTecla(s.prefs.getInt("tecla_suspender",
                android.view.KeyEvent.KEYCODE_GRAVE)) + " troca seta/mira");
    }

    void remover() {
        fecharPainel();
        if (capturando && captura != null) captura.releasePointerCapture();
        capturando = false;
        for (View v : new View[]{captura, seta, icone, camada}) {
            if (v == null) continue;
            try {
                wm.removeView(v);
            } catch (IllegalArgumentException jaSaiu) {
                // o sistema já tinha removido
            }
        }
        captura = null;
    }

    private void atualizar(View v, WindowManager.LayoutParams p) {
        try {
            wm.updateViewLayout(v, p);
        } catch (IllegalArgumentException ignorado) {
        }
    }

    boolean editando() {
        return editando || menuAberto;
    }

    boolean hudEscondido() {
        return hudEscondido;
    }

    boolean esperandoTecla() {
        return esperando != null;
    }

    void teclaEscolhida(int k) {
        IntConsumer x = esperando;
        esperando = null;
        if (x == null) return;
        x.accept(k);
        s.salvar();
        desenhar();
        montarPainel();
    }

    void alternarIcone() {
        boolean v = icone.getVisibility() != View.VISIBLE;
        icone.setVisibility(v ? View.VISIBLE : View.GONE);
        s.prefs.edit().putBoolean("icone_visivel", v).apply();
        if (!v) abrirMenu(false);
    }

    void alternarHud() {
        hudEscondido = !hudEscondido;
        camada.setVisibility(hudEscondido ? View.INVISIBLE : View.VISIBLE);
        atualizarCaptura();
    }

    void modoMira(boolean on) {
        seta.invalidate();
        aviso(on ? "Modo mira" : "Modo seta");
    }

    void reposicionar() {
        camada.post(() -> {
            int[] onde = new int[2];
            camada.getLocationOnScreen(onde);
            MapeadorService.origemX = onde[0];
            MapeadorService.origemY = onde[1];
            desenhar();
        });
    }

    private void aviso(String t) {
        Toast.makeText(c, t, Toast.LENGTH_SHORT).show();
    }

    // ---------- mouse ----------
    private void pedirCaptura() {
        if (captura == null || capturando || !querCaptura() || !captura.hasWindowFocus()) return;
        captura.requestFocus();
        captura.requestPointerCapture();
        if (Build.VERSION.SDK_INT >= 30) captura.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_TRACKBALL);
        capturando = true;
    }

    private boolean querCaptura() {
        return !editando && !menuAberto && !hudEscondido && s.prefs.getBoolean("mouse_ligado", true);
    }

    // Menu aberto, edição ou HUD escondido: o mouse volta a ser o normal do Android
    private void atualizarCaptura() {
        if (captura == null) return;
        if (querCaptura()) {
            capturaPar.flags = BASE & ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
            atualizar(captura, capturaPar);
            captura.post(this::pedirCaptura);
        } else {
            if (capturando) captura.releasePointerCapture();
            capturando = false;
            capturaPar.flags = BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            atualizar(captura, capturaPar);
        }
        seta.invalidate();
    }

    private void mouse(MotionEvent e) {
        int acao = e.getActionMasked();
        if (acao == MotionEvent.ACTION_BUTTON_PRESS || acao == MotionEvent.ACTION_BUTTON_RELEASE) {
            int b = e.getActionButton();
            int cod = b == MotionEvent.BUTTON_PRIMARY ? Mapa.MOUSE_E
                    : b == MotionEvent.BUTTON_SECONDARY ? Mapa.MOUSE_D
                    : b == MotionEvent.BUTTON_TERTIARY ? Mapa.MOUSE_MEIO
                    : b == MotionEvent.BUTTON_BACK ? Mapa.MOUSE_4
                    : b == MotionEvent.BUTTON_FORWARD ? Mapa.MOUSE_5 : 0;
            if (cod != 0) botaoMouse(cod, acao == MotionEvent.ACTION_BUTTON_PRESS);
            return;
        }
        if (acao == MotionEvent.ACTION_SCROLL) {
            float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v == 0) return;
            if (!s.mira()) {
                s.rolarSeta(setaX - MapeadorService.origemX, setaY - MapeadorService.origemY, v > 0);
            } else {
                int cod = v > 0 ? Mapa.RODA_CIMA : Mapa.RODA_BAIXO;
                s.entrada(cod, true, false);
                s.entrada(cod, false, false);
            }
            return;
        }
        // soma também os movimentos agrupados pelo Android (sem isso a mira "perde" movimento)
        float dx = 0, dy = 0;
        for (int i = 0; i < e.getHistorySize(); i++) {
            dx += e.getHistoricalX(i);
            dy += e.getHistoricalY(i);
        }
        dx += e.getX();
        dy += e.getY();
        if (dx == 0 && dy == 0) return;
        if (s.mira()) {
            s.mouseMovido(dx, dy);
        } else {
            float k = s.prefs.getInt("seta_vel", 130) / 100f;
            android.graphics.Point t = s.tela();
            setaX = Math.max(0, Math.min(t.x - 1, setaX + dx * k));
            setaY = Math.max(0, Math.min(t.y - 1, setaY + dy * k));
            seta.invalidate();
            s.arrastarSeta(setaX - MapeadorService.origemX, setaY - MapeadorService.origemY);
        }
    }

    private void botaoMouse(int cod, boolean baixo) {
        if (s.mira() || cod == s.prefs.getInt("tecla_suspender", android.view.KeyEvent.KEYCODE_GRAVE)) {
            s.entrada(cod, baixo, false);
        } else if (cod == Mapa.MOUSE_E) {
            float x = setaX - MapeadorService.origemX, y = setaY - MapeadorService.origemY;
            if (s.motorTurbo()) s.cliqueSeta(baixo, x, y);
            else s.cliqueSetaBasico(baixo, x, y);
        }
    }

    // ---------- seta ----------
    private final class Seta extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Bitmap skin;

        Seta(Context ctx) {
            super(ctx);
            File f = new File(ctx.getFilesDir(), "seta_skin.png");
            if (s.prefs.getBoolean("seta_skin_ativa", false) && f.exists()) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 256);
                o.inJustDecodeBounds = false;
                skin = BitmapFactory.decodeFile(f.getPath(), o);
            }
        }

        void semSkin() {
            skin = null;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (s.mira() || !querCaptura()) return;
            float x = setaX - MapeadorService.origemX, y = setaY - MapeadorService.origemY;
            float t = dp(s.prefs.getInt("seta_tam", 22));
            if (skin != null) {
                canvas.drawBitmap(skin, null, new RectF(x, y, x + t * 1.4f, y + t * 1.4f), p);
                return;
            }
            Path a = new Path();
            a.moveTo(x, y);
            a.lineTo(x, y + t);
            a.lineTo(x + t * 0.27f, y + t * 0.75f);
            a.lineTo(x + t * 0.45f, y + t * 1.12f);
            a.lineTo(x + t * 0.62f, y + t * 1.04f);
            a.lineTo(x + t * 0.45f, y + t * 0.68f);
            a.lineTo(x + t * 0.8f, y + t * 0.68f);
            a.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(CORES_SETA[s.prefs.getInt("seta_cor", 0) % CORES_SETA.length]);
            canvas.drawPath(a, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.5f));
            p.setColor(0xFF000000);
            canvas.drawPath(a, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    // ---------- botões desenhados sobre o jogo ----------
    private void desenhar() {
        camada.removeAllViews();
        camada.setBackgroundColor(editando ? 0x55000000 : 0);
        int w = camada.getWidth(), h = camada.getHeight();
        if (w == 0 || h == 0) return;
        Mapa m = s.mapa;
        if (m.joyLigado) {
            String t = Mapa.nomeTecla(m.joyTeclas[0]) + "\n" + Mapa.nomeTecla(m.joyTeclas[1]) + " "
                    + Mapa.nomeTecla(m.joyTeclas[2]) + " " + Mapa.nomeTecla(m.joyTeclas[3]);
            bolha(t, m.joyX, m.joyY, dp(m.joyRaio) * 2, 45, false, (x, y) -> {
                m.joyX = x;
                m.joyY = y;
            }, () -> abrirPagina("joy"));
        }
        if (m.vistaLigada) {
            bolha("VISTA", m.vistaX, m.vistaY, dp(64), 45, false, (x, y) -> {
                m.vistaX = x;
                m.vistaY = y;
            }, () -> abrirPagina("mouse"));
        }
        for (Mapa.Botao b : m.botoes) {
            String t = b.nome.isEmpty() ? Mapa.nomeTecla(b.tecla) : b.nome;
            bolha(t, b.x, b.y, dp(b.tamanho), b.alfa, b == selecionado, (x, y) -> {
                b.x = x;
                b.y = y;
            }, () -> {
                selecionado = b;
                abrirPagina("editar");
            });
        }
    }

    private interface Posicao {
        void nova(float x, float y);
    }

    private void bolha(String rotulo, float fx, float fy, int tam, int alfa, boolean marcada,
                       Posicao mover, Runnable tocar) {
        TextView v = Estilo.texto(c, rotulo, rotulo.length() > 3 ? 10 : 14, Estilo.TEXTO, true);
        v.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(marcada ? 0xCC7C3AED : 0x88000000);
        g.setStroke(dp(2), marcada ? 0xFFFFFFFF : Estilo.ROXO);
        v.setBackground(g);
        v.setAlpha(editando ? 1f : alfa / 100f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(tam, tam);
        camada.addView(v, lp);
        v.setX(fx * camada.getWidth() - tam / 2f);
        v.setY(fy * camada.getHeight() - tam / 2f);
        if (!editando) return;
        final float[] ini = new float[4];
        final boolean[] andou = new boolean[1];
        v.setOnTouchListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                ini[0] = e.getRawX();
                ini[1] = e.getRawY();
                ini[2] = view.getX();
                ini[3] = view.getY();
                andou[0] = false;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = e.getRawX() - ini[0], dy = e.getRawY() - ini[1];
                if (Math.abs(dx) + Math.abs(dy) > dp(6)) andou[0] = true;
                if (andou[0]) {
                    view.setX(ini[2] + dx);
                    view.setY(ini[3] + dy);
                }
            } else if (e.getAction() == MotionEvent.ACTION_UP) {
                if (andou[0]) {
                    mover.nova(limite((view.getX() + tam / 2f) / camada.getWidth()),
                            limite((view.getY() + tam / 2f) / camada.getHeight()));
                    s.salvar();
                } else {
                    tocar.run();
                }
            }
            return true;
        });
    }

    private float limite(float v) {
        return Math.max(0.01f, Math.min(0.99f, v));
    }

    // ---------- menu ----------
    private void abrirMenu(boolean abrir) {
        if (abrir == menuAberto) return;
        s.soltarTudo();
        menuAberto = abrir;
        if (abrir) {
            editando = true;
            pagina = "botoes";
            selecionado = null;
        } else {
            editando = false;
            esperando = null;
            selecionado = null;
            s.salvar();
        }
        camadaPar.flags = BASE | (abrir ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        atualizar(camada, camadaPar);
        atualizarCaptura();
        desenhar();
        if (abrir) montarPainel();
        else fecharPainel();
    }

    private void fecharPainel() {
        if (painel == null) return;
        try {
            wm.removeView(painel);
        } catch (IllegalArgumentException ignorado) {
        }
        painel = null;
    }

    private void abrirPagina(String p) {
        pagina = p;
        esperando = null;
        desenhar();
        montarPainel();
    }

    private void montarPainel() {
        if (!menuAberto) return;
        fecharPainel();
        painel = new LinearLayout(c);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setPadding(dp(10), dp(8), dp(10), dp(8));
        painel.setBackground(Estilo.fundo(c, 0xF20C0912, 18, Estilo.ROXO));

        linhaBotoes(painel,
                Estilo.botao(c, "⇄", false, () -> {
                    painelNaDireita = !painelNaDireita;
                    montarPainel();
                }),
                Estilo.botao(c, "Perfil " + s.slot, false, () -> abrirPagina("perfis")),
                Estilo.botao(c, "✓ Jogar", true, () -> abrirMenu(false)));
        linhaBotoes(painel,
                aba("Botões", "botoes"), aba("Mouse", "mouse"), aba("Andar", "joy"), aba("Mais", "mais"));

        ScrollView rolagem = new ScrollView(c);
        LinearLayout corpo = new LinearLayout(c);
        corpo.setOrientation(LinearLayout.VERTICAL);
        rolagem.addView(corpo);
        painel.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1f));

        if (esperando != null) paginaEsperar(corpo);
        else if (pagina.equals("editar") && selecionado != null) paginaEditar(corpo, selecionado);
        else if (pagina.equals("mouse")) paginaMouse(corpo);
        else if (pagina.equals("joy")) paginaJoy(corpo);
        else if (pagina.equals("perfis")) paginaPerfis(corpo);
        else if (pagina.equals("mais")) paginaMais(corpo);
        else paginaBotoes(corpo);

        android.graphics.Point t = s.tela();
        painelPar = parametros(Math.min(dp(290), t.x - dp(20)), t.y - dp(16), BASE);
        painelPar.x = painelNaDireita ? t.x - painelPar.width - dp(8) : dp(8);
        painelPar.y = dp(8);
        wm.addView(painel, painelPar);
    }

    private TextView aba(String nome, String chave) {
        return Estilo.botao(c, nome, pagina.equals(chave), () -> abrirPagina(chave));
    }

    private void linhaBotoes(LinearLayout pai, View... vs) {
        LinearLayout l = new LinearLayout(c);
        for (View v : vs) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(dp(3), dp(3), dp(3), dp(3));
            l.addView(v, p);
        }
        pai.addView(l, new LinearLayout.LayoutParams(-1, -2));
    }

    private void nota(LinearLayout l, String t) {
        TextView v = Estilo.texto(c, t, 12, Estilo.SUB, false);
        v.setPadding(dp(4), dp(6), dp(4), dp(4));
        l.addView(v);
    }

    private interface Ler {
        int valor();
    }

    // Linha "nome  −  valor  +"
    private void passo(LinearLayout l, String nome, Ler ler, IntConsumer gravar,
                       int min, int max, int de, String unidade) {
        LinearLayout linha = new LinearLayout(c);
        linha.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Estilo.texto(c, nome, 12, Estilo.TEXTO, false);
        linha.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView v = Estilo.texto(c, ler.valor() + unidade, 13, Estilo.LILAS, true);
        v.setGravity(Gravity.CENTER);
        IntConsumer mudar = d -> {
            gravar.accept(Math.max(min, Math.min(max, ler.valor() + d)));
            v.setText(ler.valor() + unidade);
            s.salvar();
            desenhar();
        };
        linha.addView(Estilo.botao(c, "−", false, () -> mudar.accept(-de)), new LinearLayout.LayoutParams(dp(42), -2));
        linha.addView(v, new LinearLayout.LayoutParams(dp(62), -2));
        linha.addView(Estilo.botao(c, "+", false, () -> mudar.accept(de)), new LinearLayout.LayoutParams(dp(42), -2));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(3), dp(3), dp(3), dp(3));
        l.addView(linha, p);
    }

    private void chave(LinearLayout l, String nome, boolean ligado, Runnable trocar) {
        linhaBotoes(l, Estilo.botao(c, nome + (ligado ? ":  LIGADO" : ":  desligado"), ligado, () -> {
            trocar.run();
            s.salvar();
            desenhar();
            montarPainel();
        }));
    }

    private void pedirTecla(String titulo, IntConsumer gravar) {
        esperandoTitulo = titulo;
        esperando = gravar;
        montarPainel();
    }

    private void paginaEsperar(LinearLayout l) {
        nota(l, esperandoTitulo + "\nAperte a tecla no teclado, ou escolha um botão do mouse:");
        int[] m = {Mapa.MOUSE_E, Mapa.MOUSE_D, Mapa.MOUSE_MEIO, Mapa.MOUSE_4, Mapa.MOUSE_5,
                Mapa.RODA_CIMA, Mapa.RODA_BAIXO};
        String[] n = {"Esquerdo", "Direito", "Meio", "Lateral 4", "Lateral 5", "Roda ↑", "Roda ↓"};
        for (int i = 0; i < m.length; i += 2) {
            final int a = m[i];
            View um = Estilo.botao(c, n[i], false, () -> teclaEscolhida(a));
            if (i + 1 < m.length) {
                final int b = m[i + 1];
                linhaBotoes(l, um, Estilo.botao(c, n[i + 1], false, () -> teclaEscolhida(b)));
            } else {
                linhaBotoes(l, um);
            }
        }
        linhaBotoes(l,
                Estilo.botao(c, "Sem tecla", false, () -> teclaEscolhida(0)),
                Estilo.botao(c, "Cancelar", false, () -> {
                    esperando = null;
                    montarPainel();
                }));
    }

    private void novoBotao(String tipo) {
        Mapa.Botao b = new Mapa.Botao();
        b.tipo = tipo;
        // cada botão novo nasce um pouco ao lado do anterior
        int n = s.mapa.botoes.size();
        b.x = 0.40f + (n % 5) * 0.05f;
        b.y = 0.30f + (n / 5 % 4) * 0.12f;
        if (tipo.equals("habilidade")) b.distancia = 90;
        s.mapa.botoes.add(b);
        selecionado = b;
        pagina = "editar";
        desenhar();
        pedirTecla("Novo botão: " + tipo, k -> b.tecla = k);
    }

    private void paginaBotoes(LinearLayout l) {
        nota(l, "Adicione um botão e arraste até o lugar no jogo. Toque num botão para editar.");
        for (int i = 0; i < Mapa.TIPOS.length; i += 2) {
            final String a = Mapa.TIPOS[i], b = Mapa.TIPOS[i + 1];
            linhaBotoes(l, Estilo.botao(c, "+ " + Mapa.NOMES_TIPOS[i], false, () -> novoBotao(a)),
                    Estilo.botao(c, "+ " + Mapa.NOMES_TIPOS[i + 1], false, () -> novoBotao(b)));
        }
        linhaBotoes(l, Estilo.botao(c, "+ Botão de ATIRAR (segue a mira)", false, () -> {
            novoBotao("segurar");
            selecionado.segueMira = true;
            selecionado.tecla = Mapa.MOUSE_E;
            esperando = null;
            s.salvar();
            desenhar();
            montarPainel();
        }));
    }

    private void paginaEditar(LinearLayout l, Mapa.Botao b) {
        linhaBotoes(l, Estilo.botao(c, "Tecla: " + Mapa.nomeTecla(b.tecla) + "  (trocar)", true,
                () -> pedirTecla("Trocar tecla", k -> b.tecla = k)));
        for (int i = 0; i < Mapa.TIPOS.length; i += 2) {
            TextView[] par = new TextView[2];
            for (int j = 0; j < 2; j++) {
                final String t = Mapa.TIPOS[i + j];
                par[j] = Estilo.botao(c, Mapa.NOMES_TIPOS[i + j], b.tipo.equals(t), () -> {
                    s.soltarTudo();
                    b.tipo = t;
                    s.salvar();
                    montarPainel();
                });
            }
            linhaBotoes(l, par[0], par[1]);
        }
        for (int i = 0; i < Mapa.TIPOS.length; i++) {
            if (Mapa.TIPOS[i].equals(b.tipo)) nota(l, Mapa.AJUDA_TIPOS[i]);
        }
        passo(l, "Tamanho", () -> b.tamanho, v -> b.tamanho = v, 28, 110, 4, "");
        passo(l, "Visibilidade", () -> b.alfa, v -> b.alfa = v, 0, 100, 10, "%");
        passo(l, "Atraso", () -> b.atraso, v -> b.atraso = v, 0, 1000, 10, " ms");
        passo(l, "Duração do toque", () -> b.duracao, v -> b.duracao = v, 20, 1500, 10, " ms");
        if (b.tipo.equals("turbo")) {
            passo(l, "Repetir a cada", () -> b.intervalo, v -> b.intervalo = v, 30, 500, 10, " ms");
        }
        if (b.tipo.equals("deslizar")) {
            String[] dir = {"Cima", "Baixo", "Esquerda", "Direita"};
            linhaBotoes(l, Estilo.botao(c, "Direção: " + dir[b.direcao], false, () -> {
                b.direcao = (b.direcao + 1) % 4;
                s.salvar();
                montarPainel();
            }));
        }
        if (b.tipo.equals("deslizar") || b.tipo.equals("habilidade")) {
            passo(l, "Distância", () -> b.distancia, v -> b.distancia = v, 30, 400, 10, "");
        }
        passo(l, "Sensibilidade enquanto ativo", () -> b.precisao, v -> b.precisao = v, 10, 200, 5, "%");
        if (b.tipo.equals("segurar")) {
            chave(l, "Segue a mira", b.segueMira, () -> b.segueMira = !b.segueMira);
        }
        linhaBotoes(l,
                Estilo.botao(c, "Duplicar", false, () -> {
                    try {
                        Mapa.Botao n = Mapa.Botao.de(b.json());
                        n.x = limite(n.x + 0.05f);
                        s.mapa.botoes.add(n);
                        selecionado = n;
                    } catch (Exception ignorado) {
                    }
                    s.salvar();
                    abrirPagina("editar");
                }),
                Estilo.botao(c, "Apagar", false, () -> {
                    s.mapa.botoes.remove(b);
                    selecionado = null;
                    s.salvar();
                    abrirPagina("botoes");
                }));
    }

    private void paginaJoy(LinearLayout l) {
        Mapa m = s.mapa;
        chave(l, "Analógico", m.joyLigado, () -> m.joyLigado = !m.joyLigado);
        if (!m.joyLigado) return;
        nota(l, "Arraste o círculo até o analógico do jogo. Toque numa tecla para trocar.");
        String[] n = {"Frente", "Esquerda", "Trás", "Direita"};
        TextView[] t = new TextView[4];
        for (int i = 0; i < 4; i++) {
            final int j = i;
            t[i] = Estilo.botao(c, n[i] + ": " + Mapa.nomeTecla(m.joyTeclas[i]), false,
                    () -> pedirTecla(n[j], k -> m.joyTeclas[j] = k));
        }
        linhaBotoes(l, t[0], t[2]);
        linhaBotoes(l, t[1], t[3]);
        linhaBotoes(l, Estilo.botao(c, "Correr: " + Mapa.nomeTecla(m.joyCorrer), false,
                        () -> pedirTecla("Tecla de correr", k -> m.joyCorrer = k)),
                Estilo.botao(c, "Andar: " + Mapa.nomeTecla(m.joyAndar), false,
                        () -> pedirTecla("Tecla de andar devagar", k -> m.joyAndar = k)));
        passo(l, "Raio", () -> m.joyRaio, v -> m.joyRaio = v, 30, 160, 5, "");
        passo(l, "Força ao correr", () -> m.joyForcaCorrer, v -> m.joyForcaCorrer = v, 100, 300, 10, "%");
        passo(l, "Força ao andar", () -> m.joyForcaAndar, v -> m.joyForcaAndar = v, 20, 90, 5, "%");
    }

    private void paginaMouse(LinearLayout l) {
        Mapa m = s.mapa;
        chave(l, "Vista (câmera)", m.vistaLigada, () -> m.vistaLigada = !m.vistaLigada);
        if (m.vistaLigada) {
            nota(l, "Arraste o círculo VISTA para uma área livre no lado direito.");
            passo(l, "Sensibilidade X", () -> m.sensX, v -> m.sensX = v, 10, 500, 5, "%");
            passo(l, "Sensibilidade Y", () -> m.sensY, v -> m.sensY = v, 10, 500, 5, "%");
            chave(l, "Inverter Y", m.inverterY, () -> m.inverterY = !m.inverterY);
        }
        linhaBotoes(l, Estilo.botao(c, "Seta/Mira: " + Mapa.nomeTecla(s.prefs.getInt("tecla_suspender",
                        android.view.KeyEvent.KEYCODE_GRAVE)), true,
                () -> pedirTecla("Tecla que troca entre seta e mira",
                        k -> s.prefs.edit().putInt("tecla_suspender", k).apply())));
        chave(l, "Mira só enquanto segura", s.prefs.getBoolean("suspender_segurando", false),
                () -> s.prefs.edit().putBoolean("suspender_segurando",
                        !s.prefs.getBoolean("suspender_segurando", false)).apply());
        passo(l, "Velocidade da seta", () -> s.prefs.getInt("seta_vel", 130),
                v -> s.prefs.edit().putInt("seta_vel", v).apply(), 30, 400, 10, "%");
        passo(l, "Tamanho da seta", () -> s.prefs.getInt("seta_tam", 22),
                v -> {
                    s.prefs.edit().putInt("seta_tam", v).apply();
                    seta.invalidate();
                }, 12, 60, 2, "");
        linhaBotoes(l, Estilo.botao(c, "Mudar cor da seta", false, () -> {
            s.prefs.edit().putInt("seta_cor", (s.prefs.getInt("seta_cor", 0) + 1) % CORES_SETA.length)
                    .putBoolean("seta_skin_ativa", false).apply();
            seta.semSkin();
            aviso("Cor trocada");
        }));
    }

    private void paginaPerfis(LinearLayout l) {
        nota(l, "Três perfis por jogo. Tudo é salvo sozinho.");
        for (int i = 1; i <= 3; i++) {
            final int n = i;
            linhaBotoes(l, Estilo.botao(c, "Perfil " + i, s.slot == i, () -> {
                s.salvar();
                s.trocarPerfil(n);
                selecionado = null;
                abrirPagina("perfis");
            }));
        }
        linhaBotoes(l,
                Estilo.botao(c, "Copiar código", false, () -> {
                    ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE))
                            .setPrimaryClip(ClipData.newPlainText("EduSense", s.mapa.codigo()));
                    aviso("Código copiado");
                }),
                Estilo.botao(c, "Colar código", false, this::colar));
    }

    // Para ler a área de transferência o menu precisa ter o foco por um instante
    private void colar() {
        painelPar.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        atualizar(painel, painelPar);
        painel.postDelayed(() -> {
            ClipData d = ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE)).getPrimaryClip();
            Mapa novo = d == null || d.getItemCount() == 0 ? null
                    : Mapa.doCodigo(String.valueOf(d.getItemAt(0).getText()));
            if (novo == null) {
                aviso("Copie um código do EduSense antes");
            } else {
                s.soltarTudo();
                s.mapa = novo;
                s.salvar();
                aviso("Perfil colado");
            }
            desenhar();
            montarPainel();
        }, 300);
    }

    private void paginaMais(LinearLayout l) {
        String[] motores = {"Automático", "Turbo (Shizuku)", "Básico (só acessibilidade)"};
        nota(l, "Motor de toque. Turbo aceita vários dedos ao mesmo tempo. "
                + "Básico só faz toques e deslizes, um por vez.");
        for (int i = 0; i < 3; i++) {
            final int n = i;
            linhaBotoes(l, Estilo.botao(c, motores[i], s.prefs.getInt("motor", 0) == i, () -> {
                s.soltarTudo();
                s.prefs.edit().putInt("motor", n).apply();
                montarPainel();
            }));
        }
        chave(l, "Mouse no mapeador", s.prefs.getBoolean("mouse_ligado", true),
                () -> s.prefs.edit().putBoolean("mouse_ligado",
                        !s.prefs.getBoolean("mouse_ligado", true)).apply());
        linhaBotoes(l, Estilo.botao(c, "Esconder HUD: " + Mapa.nomeTecla(s.prefs.getInt("tecla_esconder",
                        android.view.KeyEvent.KEYCODE_F2)), false,
                () -> pedirTecla("Tecla que esconde o HUD",
                        k -> s.prefs.edit().putInt("tecla_esconder", k).apply())));
        nota(l, "F1 mostra ou esconde o ícone E.");
        linhaBotoes(l, Estilo.botao(c, "Fechar o mapeador", false, () -> {
            s.salvar();
            s.fecharOverlay();
        }));
    }
}
