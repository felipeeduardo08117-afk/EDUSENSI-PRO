package com.meuapp.ajustes;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

// Abre o seletor de imagens, copia o PNG escolhido para o app e fecha.
// A seta do mouse usa essa cópia no lugar da seta padrão.
public class ImportarSetaActivity extends Activity {

    private static final int PEDIDO = 77;

    @Override
    protected void onCreate(Bundle salvo) {
        super.onCreate(salvo);
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/png");
        startActivityForResult(i, PEDIDO);
    }

    @Override
    protected void onActivityResult(int pedido, int resultado, Intent dados) {
        super.onActivityResult(pedido, resultado, dados);
        if (pedido == PEDIDO && resultado == RESULT_OK && dados != null && dados.getData() != null) {
            try (InputStream in = getContentResolver().openInputStream(dados.getData());
                 OutputStream out = new FileOutputStream(new File(getFilesDir(), "seta_skin.png"))) {
                if (in == null) throw new IllegalStateException("sem arquivo");
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                getSharedPreferences("config", MODE_PRIVATE).edit().putBoolean("seta_skin_ativa", true).apply();
                Toast.makeText(this, "Seta importada. Abra Ajustes no mapeador para ver.", Toast.LENGTH_LONG).show();
            } catch (Exception erro) {
                Toast.makeText(this, "Não foi possível importar essa imagem.", Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }
}
