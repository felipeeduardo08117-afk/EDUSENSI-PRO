package com.meuapp.ajustes;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;

// Mouse Pro: tela de diagnóstico. Mostra ao vivo os eventos de entrada (cliques e movimento do mouse)
// lidos pelo Shizuku com "getevent". Serve para descobrir os nomes exatos que o aparelho manda.
public class DiagnosticoMouseActivity extends Activity {

    private static final int MAX_CHARS = 8000;

    private final Handler tela = new Handler(Looper.getMainLooper());
    private final StringBuilder texto = new StringBuilder();
    private volatile Process processo;
    private volatile boolean capturando = false;

    private TextView status, saida;
    private ScrollView rolagem;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(0xFF0F0F14);
        raiz.setPadding(32, 32, 32, 32);

        TextView titulo = new TextView(this);
        titulo.setText("Diagnóstico do mouse");
        titulo.setTextColor(Color.WHITE);
        titulo.setTextSize(22);
        titulo.setTypeface(null, Typeface.BOLD);
        raiz.addView(titulo);

        status = new TextView(this);
        status.setTextColor(0xFFB8B8C4);
        status.setTextSize(13);
        status.setPadding(0, 12, 0, 12);
        raiz.addView(status);

        Button testar = botao("Testar Shizuku");
        testar.setOnClickListener(v -> testarShizuku());
        raiz.addView(testar);

        Button dispositivos = botao("Listar dispositivos de entrada");
        dispositivos.setOnClickListener(v -> listarDispositivos());
        raiz.addView(dispositivos);

        Button capturar = botao("Começar captura ao vivo");
        capturar.setOnClickListener(v -> iniciarCaptura());
        raiz.addView(capturar);

        Button parar = botao("Parar captura");
        parar.setOnClickListener(v -> pararCaptura());
        raiz.addView(parar);

        Button limpar = botao("Limpar tela");
        limpar.setOnClickListener(v -> {
            texto.setLength(0);
            saida.setText("");
        });
        raiz.addView(limpar);

        rolagem = new ScrollView(this);
        saida = new TextView(this);
        saida.setTextColor(0xFFDDDDE8);
        saida.setTextSize(11);
        saida.setTypeface(Typeface.MONOSPACE);
        saida.setGravity(Gravity.START);
        rolagem.addView(saida);
        raiz.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1f));

        setContentView(raiz);
        status.setText("Toque em \"Testar Shizuku\" antes de tudo. Depois clique com o mouse "
                + "enquanto a captura estiver ligada.");
    }

    private void testarShizuku() {
        status.setText("Testando o Shizuku...");
        new Thread(() -> {
            String resposta;
            try {
                resposta = MainActivity.executar("id");
            } catch (Exception erro) {
                resposta = "Erro: " + erro.getMessage();
            }
            final String r = resposta == null ? "" : resposta.trim();
            tela.post(() -> status.setText(r.isEmpty()
                    ? "Shizuku não respondeu. Ligue o Shizuku e autorize o Edusensi Pro."
                    : "Shizuku respondeu: " + r));
        }).start();
    }

    // Mostra só as linhas úteis: nomes dos aparelhos e os que têm botões e movimento do mouse
    private void listarDispositivos() {
        status.setText("Lendo dispositivos...");
        new Thread(() -> {
            String resposta;
            try {
                resposta = MainActivity.executar("getevent -pl");
            } catch (Exception erro) {
                resposta = "Erro: " + erro.getMessage();
            }
            final String r = resposta == null ? "" : resposta;
            tela.post(() -> {
                adicionar("--- dispositivos ---\n" + r + "\n--- fim ---");
                status.setText("Dispositivos listados. Procure o mouse (BTN_LEFT, REL_X).");
            });
        }).start();
    }

    private void iniciarCaptura() {
        if (capturando) {
            status.setText("A captura já está ligada.");
            return;
        }
        capturando = true;
        status.setText("Captura ligada. Clique e mexa o mouse agora.");
        new Thread(() -> {
            try {
                processo = MainActivity.abrirProcesso("getevent -l");
                BufferedReader r = new BufferedReader(new InputStreamReader(processo.getInputStream()));
                String linha;
                while (capturando && (linha = r.readLine()) != null) {
                    final String l = linha;
                    tela.post(() -> adicionar(l));
                }
            } catch (Exception erro) {
                final String msg = erro.getMessage();
                tela.post(() -> {
                    adicionar("Erro na captura: " + msg + " (o Shizuku está ligado?)");
                    status.setText("A captura não iniciou.");
                });
            } finally {
                capturando = false;
            }
        }).start();
    }

    private void pararCaptura() {
        capturando = false;
        Process p = processo;
        if (p != null) p.destroy();
        processo = null;
        status.setText("Captura parada.");
    }

    private void adicionar(String linha) {
        texto.append(linha).append('\n');
        if (texto.length() > MAX_CHARS) {
            texto.delete(0, texto.length() - MAX_CHARS);
        }
        saida.setText(texto.toString());
        rolagem.post(() -> rolagem.fullScroll(ScrollView.FOCUS_DOWN));
    }

    private Button botao(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        GradientDrawable fundo = new GradientDrawable();
        fundo.setColor(0xFF2D2D3D);
        fundo.setCornerRadius(24);
        b.setBackground(fundo);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, 6, 0, 6);
        b.setLayoutParams(p);
        return b;
    }

    @Override
    protected void onDestroy() {
        pararCaptura();
        super.onDestroy();
    }
}
