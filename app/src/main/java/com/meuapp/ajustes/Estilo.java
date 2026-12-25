package com.meuapp.ajustes;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

// Cores e peças visuais do EduSense Pro (preto, roxo e branco).
final class Estilo {

    static final int ROXO = 0xFFA855F7;
    static final int ROXO_FORTE = 0xFF7C3AED;
    static final int LILAS = 0xFFD8B4FE;
    static final int CIANO = 0xFF22D3EE;
    static final int TEXTO = 0xFFFFFFFF;
    static final int SUB = 0xFFAAA3BD;
    static final int CARTAO = 0xEB110D18;
    static final int BORDA = 0x40A855F7;
    static final int APAGADO = 0x1FFFFFFF;
    static final int VERDE = 0xFF4ADE80;
    static final int AMBAR = 0xFFFBBF24;

    private Estilo() {
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView texto(Context c, String s, float tamanho, int cor, boolean forte) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(tamanho);
        t.setTextColor(cor);
        t.setTypeface(Typeface.create("sans-serif-medium", forte ? Typeface.BOLD : Typeface.NORMAL));
        return t;
    }

    static GradientDrawable fundo(Context c, int cor, int raio, int borda) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(cor);
        g.setCornerRadius(dp(c, raio));
        if (borda != 0) g.setStroke(dp(c, 1), borda);
        return g;
    }

    static GradientDrawable degrade(Context c, int raio) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFC026D3, ROXO_FORTE});
        g.setCornerRadius(dp(c, raio));
        g.setStroke(dp(c, 1), 0x80FFFFFF);
        return g;
    }

    static Drawable botaoFundo(Context c, boolean marcado) {
        Drawable base = marcado ? degrade(c, 14) : fundo(c, APAGADO, 14, 0x30FFFFFF);
        return new RippleDrawable(ColorStateList.valueOf(0x66FFFFFF), base, null);
    }

    // Botão com efeito de clique (encolhe e acende)
    static TextView botao(Context c, String s, boolean marcado, Runnable acao) {
        TextView t = texto(c, s, 13, TEXTO, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 12), dp(c, 11), dp(c, 12), dp(c, 11));
        t.setBackground(botaoFundo(c, marcado));
        t.setOnClickListener(v -> {
            animar(v);
            if (acao != null) acao.run();
        });
        return t;
    }

    static void animar(View v) {
        v.animate().cancel();
        v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(70).withEndAction(() ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()).start();
    }

    // Ícones das abas, desenhados pelo próprio app (grade de 24 x 24)
    static class Icone extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String qual;

        Icone(Context c, String qual) {
            super(c);
            this.qual = qual;
        }

        private void cheio(int cor) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(cor);
        }

        private void traco(float largura) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(largura);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(TEXTO);
        }

        @Override
        protected void onDraw(Canvas c) {
            c.scale(getWidth() / 24f, getHeight() / 24f);
            Path a = new Path();
            switch (qual) {
                case "jogos":      // controle
                    traco(1.8f);
                    c.drawRoundRect(new RectF(2, 6, 22, 18), 6, 6, p);
                    c.drawLine(7, 10, 7, 14, p);
                    c.drawLine(5, 12, 9, 12, p);
                    cheio(TEXTO);
                    c.drawCircle(16, 10.5f, 1.3f, p);
                    c.drawCircle(18, 13.5f, 1.3f, p);
                    break;
                case "tela":       // monitor
                    traco(1.8f);
                    c.drawRoundRect(new RectF(2, 4, 22, 17), 2, 2, p);
                    c.drawLine(12, 17, 12, 21, p);
                    c.drawLine(7, 21, 17, 21, p);
                    break;
                case "desempenho": // foguetinho
                    cheio(TEXTO);
                    a.moveTo(12, 1);
                    a.cubicTo(17, 5, 17, 11, 15.5f, 17);
                    a.lineTo(8.5f, 17);
                    a.cubicTo(7, 11, 7, 5, 12, 1);
                    a.moveTo(8, 11);
                    a.lineTo(4, 16);
                    a.lineTo(4, 19);
                    a.lineTo(9, 16);
                    a.moveTo(16, 11);
                    a.lineTo(20, 16);
                    a.lineTo(20, 19);
                    a.lineTo(15, 16);
                    c.drawPath(a, p);
                    cheio(ROXO_FORTE);
                    c.drawCircle(12, 8.5f, 2.2f, p);
                    cheio(CIANO);
                    Path f = new Path();
                    f.moveTo(9.5f, 18);
                    f.lineTo(14.5f, 18);
                    f.lineTo(12, 23.5f);
                    f.close();
                    c.drawPath(f, p);
                    break;
                case "mapeador":   // teclado
                    traco(1.8f);
                    c.drawRoundRect(new RectF(2, 5, 22, 19), 3, 3, p);
                    cheio(TEXTO);
                    for (int i = 0; i < 4; i++) {
                        c.drawCircle(6 + i * 4, 9.5f, 1.1f, p);
                        c.drawCircle(6 + i * 4, 12.8f, 1.1f, p);
                    }
                    c.drawRect(7, 15.2f, 17, 16.8f, p);
                    break;
                case "limpeza":    // vassoura
                    traco(2f);
                    c.drawLine(19, 3, 12, 11, p);
                    cheio(TEXTO);
                    a.moveTo(9, 9);
                    a.lineTo(15, 14);
                    a.lineTo(11, 22);
                    a.lineTo(9, 19);
                    a.lineTo(7.5f, 21);
                    a.lineTo(6, 17);
                    a.lineTo(2.5f, 17);
                    a.close();
                    c.drawPath(a, p);
                    break;
                case "mouse":
                    traco(1.8f);
                    c.drawRoundRect(new RectF(6, 2, 18, 22), 6, 6, p);
                    c.drawLine(6, 10, 18, 10, p);
                    c.drawLine(12, 2, 12, 10, p);
                    break;
                case "casa":
                    traco(1.8f);
                    a.moveTo(3, 11);
                    a.lineTo(12, 3);
                    a.lineTo(21, 11);
                    a.moveTo(5.5f, 10);
                    a.lineTo(5.5f, 21);
                    a.lineTo(18.5f, 21);
                    a.lineTo(18.5f, 10);
                    a.moveTo(10, 21);
                    a.lineTo(10, 15);
                    a.lineTo(14, 15);
                    a.lineTo(14, 21);
                    c.drawPath(a, p);
                    break;
                default:           // engrenagem
                    traco(3f);
                    for (int i = 0; i < 8; i++) {
                        double g = i * Math.PI / 4;
                        c.drawLine(12 + (float) Math.cos(g) * 7, 12 + (float) Math.sin(g) * 7,
                                12 + (float) Math.cos(g) * 9.5f, 12 + (float) Math.sin(g) * 9.5f, p);
                    }
                    traco(2.6f);
                    c.drawCircle(12, 12, 6, p);
                    cheio(TEXTO);
                    c.drawCircle(12, 12, 1.8f, p);
            }
        }
    }

    // Fundo preto com faixas largas de luz em movimento.
    // Desenha só enquanto a tela está visível: parado, não gasta nada.
    static class Fundo extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float fase = 0;
        private boolean andando = false;

        private final Runnable passo = new Runnable() {
            @Override
            public void run() {
                if (!andando) return;
                fase = (fase + 0.004f) % 1f;
                invalidate();
                postDelayed(this, 40);
            }
        };

        Fundo(Context c) {
            super(c);
        }

        void andar(boolean sim) {
            removeCallbacks(passo);
            andando = sim;
            if (sim) post(passo);
        }

        @Override
        protected void onDetachedFromWindow() {
            andar(false);
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawColor(Color.BLACK);
            float w = getWidth(), h = getHeight();
            if (w == 0) return;
            float d = getResources().getDisplayMetrics().density;
            int[] cores = {0xFFA855F7, 0xFFC026D3, 0xFF7C3AED, 0xFF22D3EE, 0xFFFFFFFF, 0xFFA855F7};
            for (int i = 0; i < cores.length; i++) {
                float f = (fase + i / (float) cores.length) % 1f;
                float x = -w * 0.6f + f * w * 2.0f;
                p.setStrokeWidth((i % 3 == 0 ? 7 : 4) * d);
                p.setStrokeCap(Paint.Cap.ROUND);
                int cor = cores[i] & 0x00FFFFFF;
                p.setShader(new LinearGradient(x, 0, x - h * 0.45f, h,
                        new int[]{cor, 0x66000000 | cor, cor}, null, Shader.TileMode.CLAMP));
                c.drawLine(x, -20, x - h * 0.45f, h + 20, p);
            }
            p.setShader(null);
        }
    }
}
