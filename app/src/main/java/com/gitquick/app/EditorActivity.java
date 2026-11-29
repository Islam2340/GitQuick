package com.gitquick.app;

import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.nio.charset.StandardCharsets;

public class EditorActivity extends AppCompatActivity {

    private GitHubApi api;
    private String repo, path, currentSha;

    private TextView tvFilePath;
    private EditText etCode;
    private ProgressBar progressBar;
    private Button btnReplaceClipboard, btnSave;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_editor);

        repo = getIntent().getStringExtra("repo");
        path = getIntent().getStringExtra("path");
        api = new GitHubApi(new PrefsManager(this).getToken());

        tvFilePath = findViewById(R.id.tvFilePath);
        etCode = findViewById(R.id.etCode);
        progressBar = findViewById(R.id.progressBar);
        btnReplaceClipboard = findViewById(R.id.btnReplaceClipboard);
        btnSave = findViewById(R.id.btnSave);

        tvFilePath.setText(path);

        btnReplaceClipboard.setOnClickListener(v -> replaceFromClipboard());
        btnSave.setOnClickListener(v -> saveFile());

        loadFile();
    }

    private void loadFile() {
        setLoading(true);
        api.getFileContent(repo, path, new GitHubApi.Callback<GitHubApi.FileData>() {
            @Override
            public void onSuccess(GitHubApi.FileData result) {
                setLoading(false);
                currentSha = result.sha;
                etCode.setText(result.text);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(EditorActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void replaceFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) {
            Toast.makeText(this, "Буфер обмена пуст", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        if (cs == null || cs.length() == 0) {
            Toast.makeText(this, "В буфере нет текста", Toast.LENGTH_SHORT).show();
            return;
        }
        etCode.setText(cs.toString());
        Toast.makeText(this, "Код заменён из буфера (" + cs.length() + " симв.)", Toast.LENGTH_SHORT).show();
    }

    private void saveFile() {
        byte[] bytes = etCode.getText().toString().getBytes(StandardCharsets.UTF_8);
        setLoading(true);
        api.uploadFile(repo, path, bytes, currentSha, "Update " + path, new GitHubApi.Callback<String>() {
            @Override
            public void onSuccess(String newSha) {
                setLoading(false);
                if (!newSha.isEmpty()) currentSha = newSha;
                Toast.makeText(EditorActivity.this, "Коммит отправлен!", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(EditorActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void setLoading(boolean loading) {
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        btnSave.setEnabled(!loading);
    }
}
