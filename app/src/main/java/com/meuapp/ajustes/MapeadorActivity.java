package com.meuapp.ajustes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

// Mouse Pro: tela para editar cada tecla do mapeador.
public class MapeadorActivity extends Activity {

    static final int DESTAQUE = 0xFFFF1A1A, FUNDO = 0xFF0F0F14, CARTAO = 0xFF1C1C26, BOTAO = 0xFF2D2D3D;
    static final String[] MODOS = {"tap", "hold", "macro"};

    // Teclas que aparecem na lista (nome do KeyEvent sem o prefixo KEYCODE_)
    static final String[] TECLAS = {
            "Q", "W", "E", "R", "T", "Y", "A", "S", "D", "F", "G", "H", "Z", "X", "C", "V",
            "1", "2", "3", "4", "5", "SPACE", "SHIFT_LEFT", "CTRL_LEFT", "ALT_LEFT", "TAB",
            "ENTER", "ESCAPE", "F1", "F2", "F3", "F4", "F5", "F6"
    };

    private SharedPreferences prefs;
    private LinearLayout lista;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("config", MODE_PRIVATE);

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(FUNDO);
        raiz.setPadding(40, 40, 40, 40);

        TextView titulo = new TextView(this);
        titulo.setText("Mouse Pro");
        titulo.setTextColor(Color.WHITE);
        titulo.setTextSize(26);
        titulo.setTypeface(null, android.graphics.Typeface.BOLD);
        raiz.addView(titulo);

        raiz.addView(texto("Ative o serviço do Edusensi nas configurações de acessibilidade. "
                + "Use as coordenadas em pixels da tela. Para descobrir, ative \"Mostrar toques\" "
                + "nas opções do desenvolvedor."));

        Button ativar = botao("Ativar serviço de acessibilidade");
        ativar.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        raiz.addView(ativar);

        Button diagnostico = botao("Diagnóstico do mouse e do Shizuku");
        diagnostico.setOnClickListener(v -> startActivity(new Intent(this, DiagnosticoMouseActivity.class)));
        raiz.addView(diagnostico);

        ScrollView rolagem = new ScrollView(this);
        lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        rolagem.addView(lista);
        raiz.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1f));

        Button limpar = botao("Apagar todas as teclas");
        limpar.setOnClickListener(v -> {
            prefs.edit().clear().apply();
            montarLista();
        });
        raiz.addView(limpar);

        setContentView(raiz);
        montarLista();
    }

    private void montarLista() {
        lista.removeAllViews();
        for (String nome : TECLAS) {
            int codigo = KeyEvent.keyCodeFromString("KEYCODE_" + nome);
            if (codigo == KeyEvent.KEYCODE_UNKNOWN) continue;
            String valor = prefs.getString(MapeadorService.PREFIXO + codigo, null);
            MapeadorService.Config c = MapeadorService.Config.ler(valor);
            String resumo = c == null ? "sem mapa"
                    : c.modo + "  (" + (int) c.x + ", " + (int) c.y + ")";
            Button linha = botao(nome + "   •   " + resumo);
            linha.setOnClickListener(v -> editar(nome, codigo, c));
            lista.addView(linha);
        }
    }

    private void editar(String nome, int codigo, MapeadorService.Config atual) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(40, 20, 40, 20);

        final String[] modo = {atual == null ? "tap" : atual.modo};
        Button botaoModo = botao("Modo: " + modo[0]);
        botaoModo.setOnClickListener(v -> {
            int i = 0;
            for (int k = 0; k < MODOS.length; k++) if (MODOS[k].equals(modo[0])) i = k;
            modo[0] = MODOS[(i + 1) % MODOS.length];
            botaoModo.setText("Modo: " + modo[0]);
        });
        form.addView(botaoModo);

        EditText x = campo("Posição X (px)", atual == null ? "" : String.valueOf((int) atual.x));
        EditText y = campo("Posição Y (px)", atual == null ? "" : String.valueOf((int) atual.y));
        EditText atraso = campo("Atraso antes do toque (ms)", atual == null ? "0" : String.valueOf(atual.atraso));
        EditText duracao = campo("Duração do toque (ms)", atual == null ? "60" : String.valueOf(atual.duracao));
        EditText depois = campo("Delay entre apertos (ms)", atual == null ? "0" : String.valueOf(atual.depois));
        EditText repetir = campo("Repetir enquanto segura (1 = sim, 0 = não)",
                atual == null ? "0" : (atual.repetir ? "1" : "0"));
        EditText intervalo = campo("Intervalo da repetição (ms)",
                atual == null ? "100" : String.valueOf(atual.intervalo));
        for (EditText e : new EditText[]{x, y, atraso, duracao, depois, repetir, intervalo}) form.addView(e);

        ScrollView rolagem = new ScrollView(this);
        rolagem.addView(form);

        AlertDialog dialogo = new AlertDialog.Builder(this)
                .setTitle("Tecla " + nome)
                .setView(rolagem)
                .setPositiveButton("Salvar", null)
                .setNeutralButton("Apagar", (d, w) -> {
                    prefs.edit().remove(MapeadorService.PREFIXO + codigo).apply();
                    montarLista();
                })
                .setNegativeButton("Cancelar", null)
                .create();

        dialogo.setOnShowListener(d -> dialogo.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String valor;
            try {
                valor = modo[0] + "|" + Float.parseFloat(x.getText().toString()) + "|"
                        + Float.parseFloat(y.getText().toString()) + "|"
                        + Long.parseLong(atraso.getText().toString()) + "|"
                        + Long.parseLong(duracao.getText().toString()) + "|"
                        + Long.parseLong(depois.getText().toString()) + "|"
                        + (Integer.parseInt(repetir.getText().toString().trim()) == 1 ? "1" : "0") + "|"
                        + Long.parseLong(intervalo.getText().toString().trim());
            } catch (NumberFormatException erro) {
                aviso("Preencha números válidos.");
                return;
            }
            if (MapeadorService.Config.ler(valor) == null) {
                aviso("Não foi possível salvar esta tecla.");
                return;
            }
            prefs.edit().putString(MapeadorService.PREFIXO + codigo, valor).apply();
            dialogo.dismiss();
            montarLista();
        }));
        dialogo.show();
    }

    private EditText campo(String dica, String valor) {
        EditText e = new EditText(this);
        e.setHint(dica);
        e.setText(valor);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(0xFF8A8A99);
        return e;
    }

    private TextView texto(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(0xFFB8B8C4);
        t.setTextSize(13);
        t.setPadding(0, 16, 0, 16);
        return t;
    }

    private Button botao(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        GradientDrawable fundo = new GradientDrawable();
        fundo.setColor(BOTAO);
        fundo.setCornerRadius(24);
        b.setBackground(fundo);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, 8, 0, 8);
        b.setLayoutParams(p);
        return b;
    }

    private void aviso(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
