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
    private LinearLayout barra, painel, corpoPainel;
    private ScrollView rolagem;
    private TextView tituloPainel;
    private WindowManager.LayoutParams camadaPar, setaPar, capturaPar, iconePar, barraPar, painelPar;

    private boolean menuAberto = false, hudEscondido = false, painelEmbaixo = false;
    private boolean capturando = false;
    private String secao = null;             // "hud", "mouse", "ajustes" ou nenhuma (só a barra)
    private String subHud = "botoes";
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
                else capturando = false;
            }

            @Override
            public void onPointerCaptureChange(boolean tem) {
                super.onPointerCaptureChange(tem);
                capturando = tem;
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
        setaNaVista();
        reposicionar();
        atualizarCaptura();
        aviso("EduSense ligado · " + Mapa.nomeTecla(s.prefs.getInt("tecla_suspender",
                android.view.KeyEvent.KEYCODE_GRAVE)) + " troca seta/mira");
    }

    void remover() {
        fecharJanelas();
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
        return menuAberto;
    }

    // botões podem ser arrastados só na parte do teclado (HUD)
    private boolean arrastando() {
        return menuAberto && "hud".equals(secao);
    }

    // a seta reaparece em cima da vista
    private void setaNaVista() {
        if (!s.mapa.vistaLigada) return;
        android.graphics.Point t = s.tela();
        setaX = s.mapa.vistaX * t.x + MapeadorService.origemX;
        setaY = s.mapa.vistaY * t.y + MapeadorService.origemY;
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
        preencher();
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
        setaNaVista();
        seta.invalidate();
        aviso(on ? "Modo mira" : "Modo seta");
    }

    void reposicionar() {
        // a tela girou: o menu fecha e a seta volta para dentro da tela
        camada.post(() -> {
            if (menuAberto && camada.getWidth() > 0) abrirMenu(false);
            android.graphics.Point t = s.tela();
            setaX = Math.min(setaX, t.x - 1);
            setaY = Math.min(setaY, t.y - 1);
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
        return !hudEscondido && s.prefs.getBoolean("mouse_ligado", true);
    }

    // HUD escondido ou mouse desligado: volta o ponteiro normal do Android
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
                if (menuAberto) {
                    if (rolagem != null) rolagem.smoothScrollBy(0, v > 0 ? -dp(70) : dp(70));
                    return;
                }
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
        // escolhendo tecla: qualquer botão que não seja o esquerdo já vale (o esquerdo clica no menu)
        if (menuAberto && esperando != null && cod != Mapa.MOUSE_E) {
            if (baixo) teclaEscolhida(cod);
            return;
        }
        boolean troca = cod == s.prefs.getInt("tecla_suspender", android.view.KeyEvent.KEYCODE_GRAVE);
        if (!menuAberto && (s.mira() || troca)) {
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
        camada.setBackgroundColor(arrastando() ? 0x44000000 : 0);
        int w = camada.getWidth(), h = camada.getHeight();
        if (w == 0 || h == 0) return;
        Mapa m = s.mapa;
        if (m.joyLigado) {
            posicionar(new Analogico(), m.joyX, m.joyY, dp(m.joyRaio) * 2 + dp(16), 75, (x, y) -> {
                m.joyX = x;
                m.joyY = y;
            }, () -> abrirHud("andar"));
        }
        if (m.vistaLigada) {
            posicionar(bolha("VISTA", false), m.vistaX, m.vistaY, dp(58), 45, (x, y) -> {
                m.vistaX = x;
                m.vistaY = y;
            }, () -> abrirHud("vista"));
        }
        for (Mapa.Botao b : m.botoes) {
            String t = b.nome.isEmpty() ? Mapa.nomeTecla(b.tecla) : b.nome;
            posicionar(bolha(t, b == selecionado), b.x, b.y, dp(b.tamanho), b.alfa, (x, y) -> {
                b.x = x;
                b.y = y;
            }, () -> {
                selecionado = b;
                abrirHud("editar");
            });
        }
    }

    // Analógico: círculo, cruz no centro e uma bolinha em cada ponta (tudo anda junto)
    private final class Analogico extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Analogico() {
            super(MapeadorOverlay.this.c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            Mapa m = s.mapa;
            float meio = getWidth() / 2f, r = meio - dp(8);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x55000000);
            canvas.drawCircle(meio, meio, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setColor(Estilo.ROXO);
            canvas.drawCircle(meio, meio, r, p);
            p.setStrokeWidth(dp(1));
            p.setColor(0xFFFFFFFF);
            canvas.drawLine(meio - r, meio, meio + r, meio, p);
            canvas.drawLine(meio, meio - r, meio, meio + r, p);
            canvas.drawCircle(meio, meio, dp(9), p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Estilo.CIANO);
            canvas.drawCircle(meio, meio, dp(2), p);
            float[][] pontas = {{0, -1}, {-1, 0}, {0, 1}, {1, 0}};
            p.setTextSize(dp(11));
            p.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < 4; i++) {
                float px = meio + pontas[i][0] * r, py = meio + pontas[i][1] * r;
                p.setColor(Estilo.ROXO);
                canvas.drawCircle(px, py, dp(6), p);
                p.setColor(0xFFFFFFFF);
                canvas.drawText(Mapa.nomeTecla(m.joyTeclas[i]),
                        meio + pontas[i][0] * (r - dp(18)), meio + pontas[i][1] * (r - dp(18)) + dp(4), p);
            }
        }
    }

    private TextView bolha(String rotulo, boolean marcada) {
        TextView v = Estilo.texto(c, rotulo, rotulo.length() > 3 ? 10 : 14, Estilo.TEXTO, true);
        v.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(marcada ? 0xCC7C3AED : 0x88000000);
        g.setStroke(dp(2), marcada ? 0xFFFFFFFF : Estilo.ROXO);
        v.setBackground(g);
        return v;
    }

    private interface Posicao {
        void nova(float x, float y);
    }

    private void posicionar(View v, float fx, float fy, int tam, int alfa, Posicao mover, Runnable tocar) {
        v.setAlpha(arrastando() ? 1f : alfa / 100f);
        camada.addView(v, new FrameLayout.LayoutParams(tam, tam));
        v.setX(fx * camada.getWidth() - tam / 2f);
        v.setY(fy * camada.getHeight() - tam / 2f);
        if (!arrastando()) return;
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
                if (Math.abs(dx) + Math.abs(dy) > dp(5)) andou[0] = true;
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
                    camada.post(tocar);
                }
            }
            return true;
        });
    }

    private float limite(float v) {
        return Math.max(0.01f, Math.min(0.99f, v));
    }

    // ---------- menu: barra com ícones e um painel largo ----------
    private void abrirMenu(boolean abrir) {
        if (abrir == menuAberto) return;
        s.definirMira(false);
        s.soltarTudo();
        menuAberto = abrir;
        secao = null;
        selecionado = null;
        esperando = null;
        atualizarCamada();
        desenhar();
        if (abrir) {
            criarBarra();
        } else {
            s.salvar();
            fecharJanelas();
        }
        atualizarCaptura();
    }

    private void atualizarCamada() {
        camadaPar.flags = BASE | (arrastando() ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        atualizar(camada, camadaPar);
    }

    private void tirar(View v) {
        if (v == null) return;
        try {
            wm.removeView(v);
        } catch (IllegalArgumentException ignorado) {
        }
    }

    private void fecharJanelas() {
        tirar(barra);
        tirar(painel);
        barra = null;
        painel = null;
        rolagem = null;
    }

    // a seta precisa ficar por cima do menu
    private void setaNaFrente() {
        tirar(seta);
        wm.addView(seta, setaPar);
    }

    private void criarBarra() {
        tirar(barra);
        barra = new LinearLayout(c);
        barra.setPadding(dp(8), dp(4), dp(8), dp(4));
        barra.setBackground(Estilo.fundo(c, 0xF20C0912, 26, Estilo.ROXO));
        icone("mapeador", "Teclas", "hud".equals(secao), () -> escolher("hud"));
        icone("mouse", "Mouse", "mouse".equals(secao), () -> escolher("mouse"));
        icone("ajustes", "Ajustes", "ajustes".equals(secao), () -> escolher("ajustes"));
        icone("casa", "Início", false, this::irParaOApp);
        TextView ok = Estilo.botao(c, "✓ Jogar", true, () -> abrirMenu(false));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(84), -2);
        p.gravity = Gravity.CENTER_VERTICAL;
        p.setMargins(dp(6), 0, 0, 0);
        barra.addView(ok, p);
        barraPar = parametros(dp(4 * 66 + 106), dp(58), BASE);
        barraPar.x = (s.tela().x - barraPar.width) / 2;
        barraPar.y = dp(6);
        wm.addView(barra, barraPar);
        setaNaFrente();
    }

    private void icone(String desenho, String nome, boolean marcado, Runnable acao) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        if (marcado) b.setBackground(Estilo.degrade(c, 18));
        b.addView(new Estilo.Icone(c, desenho), new LinearLayout.LayoutParams(dp(24), dp(24)));
        b.addView(Estilo.texto(c, nome, 10, Estilo.TEXTO, true));
        b.setOnClickListener(v -> {
            Estilo.animar(v);
            acao.run();
        });
        barra.addView(b, new LinearLayout.LayoutParams(dp(66), -1));
    }

    private void irParaOApp() {
        abrirMenu(false);
        android.content.Intent i = new android.content.Intent(c, MainActivity.class);
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("inicio", true);
        c.startActivity(i);
        s.fecharOverlay();
    }

    private void escolher(String nova) {
        // tocar no mesmo ícone fecha o painel
        secao = nova.equals(secao) ? null : nova;
        selecionado = null;
        esperando = null;
        if ("editar".equals(subHud)) subHud = "botoes";
        atualizarCamada();
        desenhar();
        tirar(painel);
        painel = null;
        rolagem = null;
        criarBarra();
        if (secao != null) criarPainel();
    }

    private void abrirHud(String sub) {
        subHud = sub;
        esperando = null;
        desenhar();
        preencher();
    }

    private void criarPainel() {
        painel = new LinearLayout(c);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setPadding(dp(12), dp(6), dp(12), dp(8));
        painel.setBackground(Estilo.fundo(c, 0xF20C0912, 20, Estilo.ROXO));

        LinearLayout topo = new LinearLayout(c);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        tituloPainel = Estilo.texto(c, "", 15, Estilo.LILAS, true);
        topo.addView(tituloPainel, new LinearLayout.LayoutParams(0, -2, 1f));
        topo.addView(Estilo.botao(c, "⇅ Mover", false, () -> {
            painelEmbaixo = !painelEmbaixo;
            posicionarPainel();
            atualizar(painel, painelPar);
        }), new LinearLayout.LayoutParams(dp(96), -2));
        painel.addView(topo);

        rolagem = new ScrollView(c);
        corpoPainel = new LinearLayout(c);
        corpoPainel.setOrientation(LinearLayout.VERTICAL);
        rolagem.addView(corpoPainel);
        painel.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1f));

        android.graphics.Point t = s.tela();
        boolean deitado = t.x > t.y;
        painelPar = parametros(deitado ? Math.min(dp(600), t.x * 3 / 4) : t.x - dp(16),
                deitado ? Math.min(dp(240), t.y * 3 / 5) : t.y / 2, BASE);
        posicionarPainel();
        preencher();
        wm.addView(painel, painelPar);
        setaNaFrente();
    }

    private void posicionarPainel() {
        android.graphics.Point t = s.tela();
        painelPar.x = (t.x - painelPar.width) / 2;
        painelPar.y = painelEmbaixo ? t.y - painelPar.height - dp(8) : dp(70);
    }

    // Troca só o conteúdo do painel (a janela continua a mesma)
    private void preencher() {
        if (painel == null) return;
        int y = rolagem.getScrollY();
        corpoPainel.removeAllViews();
        if (esperando != null) {
            tituloPainel.setText(esperandoTitulo);
            paginaEsperar(corpoPainel);
        } else if ("mouse".equals(secao)) {
            tituloPainel.setText("Mouse e seta");
            paginaMouse(corpoPainel);
        } else if ("ajustes".equals(secao)) {
            tituloPainel.setText("Ajustes");
            paginaAjustes(corpoPainel);
        } else {
            tituloPainel.setText("Teclas do jogo (HUD)");
            paginaHud(corpoPainel);
        }
        rolagem.post(() -> {
            if (rolagem != null) rolagem.scrollTo(0, y);
        });
    }

    // ---------- peças ----------
    private void linha(LinearLayout pai, View... vs) {
        LinearLayout l = new LinearLayout(c);
        for (View v : vs) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1f);
            p.setMargins(dp(3), dp(3), dp(3), dp(3));
            l.addView(v, p);
        }
        pai.addView(l, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView botao(String t, boolean marcado, Runnable acao) {
        return Estilo.botao(c, t, marcado, acao);
    }

    private void nota(LinearLayout l, String t) {
        TextView v = Estilo.texto(c, t, 12, Estilo.SUB, false);
        v.setPadding(dp(4), dp(5), dp(4), dp(3));
        l.addView(v);
    }

    // Botão de ajuste: um toque anda um passo; segurando, repete cada vez mais rápido
    private TextView repetidor(String rotulo, Runnable acao) {
        TextView t = botao(rotulo, false, null);
        final int[] vezes = new int[1];
        final Runnable repete = new Runnable() {
            @Override
            public void run() {
                if (!t.isAttachedToWindow()) return;
                vezes[0]++;
                acao.run();
                t.postDelayed(this, vezes[0] > 12 ? 35 : 90);
            }
        };
        t.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                vezes[0] = 0;
                t.setAlpha(0.6f);
                t.postDelayed(repete, 350);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                t.removeCallbacks(repete);
                t.setAlpha(1f);
                if (a == MotionEvent.ACTION_UP && vezes[0] == 0) acao.run();
            }
            return true;
        });
        return t;
    }

    private interface Ler {
        int valor();
    }

    // "nome   −10  −1  valor  +1  +10"
    private void passo(LinearLayout l, String nome, Ler ler, IntConsumer gravar,
                       int min, int max, int de, int grande, String unidade) {
        LinearLayout linha = new LinearLayout(c);
        linha.setGravity(Gravity.CENTER_VERTICAL);
        linha.addView(Estilo.texto(c, nome, 13, Estilo.TEXTO, false), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView v = Estilo.texto(c, ler.valor() + unidade, 14, Estilo.LILAS, true);
        v.setGravity(Gravity.CENTER);
        IntConsumer mudar = d -> {
            gravar.accept(Math.max(min, Math.min(max, ler.valor() + d)));
            v.setText(ler.valor() + unidade);
            s.salvar();
            desenhar();
        };
        int[] antes = grande > 0 ? new int[]{-grande, -de} : new int[]{-de};
        for (int d : antes) linha.addView(repetidor("−" + (grande > 0 ? -d : ""), () -> mudar.accept(d)), mini());
        linha.addView(v, new LinearLayout.LayoutParams(dp(64), -2));
        int[] depois = grande > 0 ? new int[]{de, grande} : new int[]{de};
        for (int d : depois) linha.addView(repetidor("+" + (grande > 0 ? d : ""), () -> mudar.accept(d)), mini());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(3), dp(3), dp(3), dp(3));
        l.addView(linha, p);
    }

    private LinearLayout.LayoutParams mini() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(50), -2);
        p.setMargins(dp(2), 0, dp(2), 0);
        return p;
    }

    private TextView chave(String nome, boolean ligado, Runnable trocar) {
        return botao(nome + (ligado ? ":  LIGADO" : ":  desligado"), ligado, () -> {
            trocar.run();
            s.salvar();
            desenhar();
            preencher();
        });
    }

    private interface Mover {
        void passo(int dx, int dy);
    }

    // setas para acertar a posição de 2 em 2 pixels
    private void ajusteFino(LinearLayout l, Mover m) {
        nota(l, "Ajuste fino da posição (cada toque anda 2 pixels):");
        int[][] d = {{-2, 0}, {0, -2}, {0, 2}, {2, 0}};
        String[] n = {"←", "↑", "↓", "→"};
        View[] bs = new View[4];
        for (int i = 0; i < 4; i++) {
            final int dx = d[i][0], dy = d[i][1];
            bs[i] = repetidor(n[i], () -> {
                m.passo(dx, dy);
                s.salvar();
                desenhar();
            });
        }
        linha(l, bs);
    }

    private void pedirTecla(String titulo, IntConsumer gravar) {
        esperandoTitulo = titulo;
        esperando = gravar;
        preencher();
    }

    private void paginaEsperar(LinearLayout l) {
        nota(l, "Aperte a tecla no teclado, ou um botão do mouse (para o esquerdo, toque em Esquerdo).");
        linha(l, botao("Esquerdo", false, () -> teclaEscolhida(Mapa.MOUSE_E)),
                botao("Direito", false, () -> teclaEscolhida(Mapa.MOUSE_D)),
                botao("Meio", false, () -> teclaEscolhida(Mapa.MOUSE_MEIO)),
                botao("Lateral 4", false, () -> teclaEscolhida(Mapa.MOUSE_4)));
        linha(l, botao("Lateral 5", false, () -> teclaEscolhida(Mapa.MOUSE_5)),
                botao("Roda ↑", false, () -> teclaEscolhida(Mapa.RODA_CIMA)),
                botao("Roda ↓", false, () -> teclaEscolhida(Mapa.RODA_BAIXO)),
                botao("Sem tecla", false, () -> teclaEscolhida(0)));
        linha(l, botao("Cancelar", false, () -> {
            esperando = null;
            preencher();
        }));
    }

    // ---------- ícone do teclado ----------
    private void paginaHud(LinearLayout l) {
        String[] chaves = {"botoes", "andar", "vista", "perfis"};
        String[] nomes = {"Botões", "Andar (WASD)", "Vista (câmera)", "Perfis e salvar"};
        View[] abas = new View[4];
        for (int i = 0; i < 4; i++) {
            final String k = chaves[i];
            abas[i] = botao(nomes[i], subHud.equals(k), () -> {
                selecionado = null;
                abrirHud(k);
            });
        }
        linha(l, abas);
        if (subHud.equals("editar") && selecionado != null) paginaEditar(l, selecionado);
        else if (subHud.equals("andar")) paginaAndar(l);
        else if (subHud.equals("vista")) paginaVista(l);
        else if (subHud.equals("perfis")) paginaPerfis(l);
        else paginaBotoes(l);
    }

    private void novoBotao(String tipo, boolean atirar) {
        Mapa.Botao b = new Mapa.Botao();
        b.tipo = tipo;
        // cada botão novo nasce um pouco ao lado do anterior
        int n = s.mapa.botoes.size();
        b.x = 0.40f + (n % 5) * 0.05f;
        b.y = 0.70f + (n / 5 % 3) * 0.09f;
        if (tipo.equals("habilidade")) b.distancia = 90;
        s.mapa.botoes.add(b);
        selecionado = b;
        subHud = "editar";
        if (atirar) {
            b.segueMira = true;
            b.tecla = Mapa.MOUSE_E;
            s.salvar();
            abrirHud("editar");
        } else {
            desenhar();
            pedirTecla("Novo botão: escolha a tecla", k -> b.tecla = k);
        }
    }

    private void paginaBotoes(LinearLayout l) {
        nota(l, "Adicione um botão e arraste até o lugar. Toque num botão da tela para editar.");
        linha(l, botao("+ ATIRAR (clica, segura e mira)", true, () -> novoBotao("segurar", true)));
        for (int i = 0; i < Mapa.TIPOS.length; i += 4) {
            View[] bs = new View[4];
            for (int j = 0; j < 4; j++) {
                final String t = Mapa.TIPOS[i + j];
                bs[j] = botao("+ " + Mapa.NOMES_TIPOS[i + j], false, () -> novoBotao(t, false));
            }
            linha(l, bs);
        }
    }

    private void paginaEditar(LinearLayout l, Mapa.Botao b) {
        linha(l, botao("Tecla: " + Mapa.nomeTecla(b.tecla) + "  (trocar)", true,
                () -> pedirTecla("Trocar a tecla", k -> b.tecla = k)));
        for (int i = 0; i < Mapa.TIPOS.length; i += 4) {
            View[] bs = new View[4];
            for (int j = 0; j < 4; j++) {
                final String t = Mapa.TIPOS[i + j];
                bs[j] = botao(Mapa.NOMES_TIPOS[i + j], b.tipo.equals(t), () -> {
                    s.soltarTudo();
                    b.tipo = t;
                    s.salvar();
                    preencher();
                });
            }
            linha(l, bs);
        }
        for (int i = 0; i < Mapa.TIPOS.length; i++) {
            if (Mapa.TIPOS[i].equals(b.tipo)) nota(l, Mapa.AJUDA_TIPOS[i]);
        }
        if (b.tipo.equals("segurar")) {
            linha(l, chave("Acompanha a mira (botão de atirar)", b.segueMira, () -> b.segueMira = !b.segueMira));
        }
        ajusteFino(l, (dx, dy) -> {
            b.x = limite(b.x + dx / (float) camada.getWidth());
            b.y = limite(b.y + dy / (float) camada.getHeight());
        });
        passo(l, "Tamanho do botão", () -> b.tamanho, v -> b.tamanho = v, 28, 110, 2, 0, "");
        passo(l, "Visibilidade", () -> b.alfa, v -> b.alfa = v, 0, 100, 10, 0, "%");
        passo(l, "Duração do toque", () -> b.duracao, v -> b.duracao = v, 0, 1500, 5, 50, " ms");
        passo(l, "Atraso antes de tocar", () -> b.atraso, v -> b.atraso = v, 0, 1000, 5, 50, " ms");
        if (b.tipo.equals("turbo")) {
            passo(l, "Repetir a cada", () -> b.intervalo, v -> b.intervalo = v, 30, 500, 5, 50, " ms");
        }
        if (b.tipo.equals("deslizar")) {
            String[] dir = {"Cima", "Baixo", "Esquerda", "Direita"};
            linha(l, botao("Direção: " + dir[b.direcao], false, () -> {
                b.direcao = (b.direcao + 1) % 4;
                s.salvar();
                preencher();
            }));
        }
        if (b.tipo.equals("deslizar") || b.tipo.equals("habilidade")) {
            passo(l, "Distância", () -> b.distancia, v -> b.distancia = v, 30, 400, 10, 0, "");
        }
        passo(l, "Mira enquanto ativo (100 = igual)", () -> b.precisao, v -> b.precisao = v, 10, 200, 5, 0, "%");
        linha(l,
                botao("Duplicar", false, () -> {
                    try {
                        Mapa.Botao n = Mapa.Botao.de(b.json());
                        n.x = limite(n.x + 0.05f);
                        s.mapa.botoes.add(n);
                        selecionado = n;
                    } catch (Exception ignorado) {
                    }
                    s.salvar();
                    abrirHud("editar");
                }),
                botao("Apagar botão", false, () -> {
                    s.soltarTudo();
                    s.mapa.botoes.remove(b);
                    selecionado = null;
                    s.salvar();
                    abrirHud("botoes");
                }));
    }

    private void paginaAndar(LinearLayout l) {
        Mapa m = s.mapa;
        linha(l, chave("Analógico", m.joyLigado, () -> m.joyLigado = !m.joyLigado));
        if (!m.joyLigado) return;
        nota(l, "Coloque a cruz no centro do analógico do jogo.");
        ajusteFino(l, (dx, dy) -> {
            m.joyX = limite(m.joyX + dx / (float) camada.getWidth());
            m.joyY = limite(m.joyY + dy / (float) camada.getHeight());
        });
        passo(l, "Tamanho do círculo", () -> m.joyRaio, v -> m.joyRaio = v, 30, 160, 2, 0, "");
        String[] n = {"Frente", "Esquerda", "Trás", "Direita"};
        View[] t = new View[4];
        for (int i = 0; i < 4; i++) {
            final int j = i;
            t[i] = botao(n[i] + ": " + Mapa.nomeTecla(m.joyTeclas[i]), false,
                    () -> pedirTecla("Tecla para " + n[j], k -> m.joyTeclas[j] = k));
        }
        linha(l, t);
        linha(l, botao("Correr: " + Mapa.nomeTecla(m.joyCorrer), false,
                        () -> pedirTecla("Tecla de correr", k -> m.joyCorrer = k)),
                botao("Andar devagar: " + Mapa.nomeTecla(m.joyAndar), false,
                        () -> pedirTecla("Tecla de andar devagar", k -> m.joyAndar = k)));
        passo(l, "Força ao correr", () -> m.joyForcaCorrer, v -> m.joyForcaCorrer = v, 100, 300, 10, 0, "%");
        passo(l, "Força ao andar", () -> m.joyForcaAndar, v -> m.joyForcaAndar = v, 20, 90, 5, 0, "%");
    }

    private void paginaVista(LinearLayout l) {
        Mapa m = s.mapa;
        linha(l, chave("Vista (o mouse gira a câmera)", m.vistaLigada, () -> m.vistaLigada = !m.vistaLigada));
        if (!m.vistaLigada) return;
        nota(l, "Deixe o círculo VISTA numa área livre do lado direito. A seta reaparece em cima dele.");
        passo(l, "Sensibilidade X (para os lados)", () -> m.sensX, v -> m.sensX = v, 1, 1000, 1, 25, "");
        passo(l, "Sensibilidade Y (cima e baixo)", () -> m.sensY, v -> m.sensY = v, 1, 1000, 1, 25, "");
        nota(l, "100 é bem lento, 500 é igual ao mouse, 1000 é bem rápido.");
        linha(l, chave("Inverter cima e baixo", m.inverterY, () -> m.inverterY = !m.inverterY));
        ajusteFino(l, (dx, dy) -> {
            m.vistaX = limite(m.vistaX + dx / (float) camada.getWidth());
            m.vistaY = limite(m.vistaY + dy / (float) camada.getHeight());
        });
    }

    private void paginaPerfis(LinearLayout l) {
        nota(l, "Três perfis por jogo. Tudo é salvo sozinho.");
        View[] bs = new View[3];
        for (int i = 0; i < 3; i++) {
            final int n = i + 1;
            bs[i] = botao("Perfil " + n, s.slot == n, () -> {
                s.salvar();
                s.trocarPerfil(n);
                selecionado = null;
                abrirHud("perfis");
            });
        }
        linha(l, bs);
        linha(l, botao("Salvar agora", true, () -> {
                    s.salvar();
                    aviso("Salvo no perfil " + s.slot);
                }),
                botao("Copiar código", false, () -> {
                    ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE))
                            .setPrimaryClip(ClipData.newPlainText("EduSense", s.mapa.codigo()));
                    aviso("Código copiado");
                }),
                botao("Colar código", false, this::colar));
    }

    // Para ler a área de transferência o painel precisa ter o foco por um instante
    private void colar() {
        painelPar.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        atualizar(painel, painelPar);
        final View alvo = painel;
        alvo.postDelayed(() -> {
            if (painel != alvo) return;
            ClipData d = ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE)).getPrimaryClip();
            Mapa novo = d == null || d.getItemCount() == 0 ? null
                    : Mapa.doCodigo(String.valueOf(d.getItemAt(0).getText()));
            // devolve o foco: o mouse volta a ser capturado
            painelPar.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            atualizar(painel, painelPar);
            if (novo == null) {
                aviso("Copie um código do EduSense antes");
            } else {
                s.soltarTudo();
                s.mapa = novo;
                s.salvar();
                aviso("Perfil colado");
            }
            desenhar();
            preencher();
        }, 300);
    }

    // ---------- ícone do mouse ----------
    private void paginaMouse(LinearLayout l) {
        linha(l, botao("Trocar seta/mira: " + Mapa.nomeTecla(s.prefs.getInt("tecla_suspender",
                                android.view.KeyEvent.KEYCODE_GRAVE)), true,
                        () -> pedirTecla("Tecla que troca entre seta e mira",
                                k -> s.prefs.edit().putInt("tecla_suspender", k).apply())),
                chave("Mira só enquanto segura", s.prefs.getBoolean("suspender_segurando", false),
                        () -> s.prefs.edit().putBoolean("suspender_segurando",
                                !s.prefs.getBoolean("suspender_segurando", false)).apply()));
        passo(l, "Velocidade da seta", () -> s.prefs.getInt("seta_vel", 130),
                v -> s.prefs.edit().putInt("seta_vel", v).apply(), 10, 1000, 1, 25, "");
        passo(l, "Tamanho da seta", () -> s.prefs.getInt("seta_tam", 22),
                v -> {
                    s.prefs.edit().putInt("seta_tam", v).apply();
                    seta.invalidate();
                }, 10, 60, 1, 0, "");
        String[] nomes = {"Branca", "Roxa", "Ciano", "Verde", "Amarela", "Rosa"};
        View[] cores = new View[CORES_SETA.length];
        for (int i = 0; i < cores.length; i++) {
            final int n = i;
            cores[i] = botao(nomes[i], s.prefs.getInt("seta_cor", 0) == n
                    && !s.prefs.getBoolean("seta_skin_ativa", false), () -> {
                s.prefs.edit().putInt("seta_cor", n).putBoolean("seta_skin_ativa", false).apply();
                seta.semSkin();
                seta.invalidate();
                preencher();
            });
        }
        nota(l, "Cor da seta:");
        linha(l, cores);
    }

    // ---------- ícone da engrenagem ----------
    private void contador() {
        if (!FpsService.algumAtivo(s.prefs)) {
            c.stopService(new android.content.Intent(c, FpsService.class));
        } else if (!android.provider.Settings.canDrawOverlays(c)) {
            aviso("Permita 'Sobrepor a outros apps' na aba Mapeador do app");
        } else {
            FpsService.aplicar(c);
        }
    }

    private void paginaAjustes(LinearLayout l) {
        linha(l, chave("Contador de FPS", s.prefs.getBoolean("fps_on", false), () -> {
                    s.prefs.edit().putBoolean("fps_on", !s.prefs.getBoolean("fps_on", false)).apply();
                    contador();
                }),
                chave("Temperatura", s.prefs.getBoolean("temp_on", false), () -> {
                    s.prefs.edit().putBoolean("temp_on", !s.prefs.getBoolean("temp_on", false)).apply();
                    contador();
                }));
        passo(l, "Tamanho do contador de FPS", () -> s.prefs.getInt("fps_tamanho", 14),
                v -> {
                    s.prefs.edit().putInt("fps_tamanho", v).apply();
                    contador();
                }, 8, 30, 1, 0, "");
        nota(l, "Motor de toque: Turbo aceita vários dedos. Básico só faz um toque por vez.");
        String[] motores = {"Automático", "Turbo (Shizuku)", "Básico"};
        View[] bs = new View[3];
        for (int i = 0; i < 3; i++) {
            final int n = i;
            bs[i] = botao(motores[i], s.prefs.getInt("motor", 0) == n, () -> {
                s.soltarTudo();
                s.prefs.edit().putInt("motor", n).apply();
                preencher();
            });
        }
        linha(l, bs);
        linha(l, chave("Mouse no mapeador", s.prefs.getBoolean("mouse_ligado", true), () -> {
                    s.prefs.edit().putBoolean("mouse_ligado", !s.prefs.getBoolean("mouse_ligado", true)).apply();
                    atualizarCaptura();
                }),
                botao("Esconder HUD: " + Mapa.nomeTecla(s.prefs.getInt("tecla_esconder",
                                android.view.KeyEvent.KEYCODE_F2)), false,
                        () -> pedirTecla("Tecla que esconde o HUD",
                                k -> s.prefs.edit().putInt("tecla_esconder", k).apply())));
        nota(l, "F1 mostra ou esconde o ícone E.");
        linha(l, botao("Fechar o mapeador", false, () -> {
            s.salvar();
            s.fecharOverlay();
        }));
    }
}
