package com.gitquick.app;

import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class EditorActivity extends AppCompatActivity {

    private GitHubApi api;
    private String repo, path, currentSha;

    private TextView tvFilePath, tvMatchCount;
    private EditText etCode, etSearchQuery;
    private LinearLayout searchBar;
    private ProgressBar progressBar;
    private Button btnSearchToggle, btnReplaceClipboard, btnSave, btnPrevMatch, btnNextMatch, btnCloseSearch;

    private final List<Integer> matchIndices = new ArrayList<>();
    private int currentMatchPos = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_editor);

        repo = getIntent().getStringExtra("repo");
        path = getIntent().getStringExtra("path");
        api = new GitHubApi(new PrefsManager(this).getToken());

        tvFilePath = findViewById(R.id.tvFilePath);
        tvMatchCount = findViewById(R.id.tvMatchCount);
        etCode = findViewById(R.id.etCode);
        etSearchQuery = findViewById(R.id.etSearchQuery);
        searchBar = findViewById(R.id.searchBar);
        progressBar = findViewById(R.id.progressBar);
        btnSearchToggle = findViewById(R.id.btnSearchToggle);
        btnReplaceClipboard = findViewById(R.id.btnReplaceClipboard);
        btnSave = findViewById(R.id.btnSave);
        btnPrevMatch = findViewById(R.id.btnPrevMatch);
        btnNextMatch = findViewById(R.id.btnNextMatch);
        btnCloseSearch = findViewById(R.id.btnCloseSearch);

        tvFilePath.setText(path);

        btnSearchToggle.setOnClickListener(v -> toggleSearchBar(true));
        btnCloseSearch.setOnClickListener(v -> toggleSearchBar(false));
        btnNextMatch.setOnClickListener(v -> jumpToMatch(1));
        btnPrevMatch.setOnClickListener(v -> jumpToMatch(-1));
        btnReplaceClipboard.setOnClickListener(v -> replaceFromClipboard());
        btnSave.setOnClickListener(v -> saveFile());

        etSearchQuery.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                runSearch(s.toString(), true);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        etSearchQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_NEXT) {
                if (matchIndices.isEmpty()) {
                    runSearch(etSearchQuery.getText().toString(), true);
                } else {
                    jumpToMatch(1);
                }
                return true;
            }
            return false;
        });

        loadFile();
    }

    private void toggleSearchBar(boolean show) {
        if (show) {
            searchBar.setVisibility(View.VISIBLE);
            etSearchQuery.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(etSearchQuery, InputMethodManager.SHOW_IMPLICIT);
            String existing = etSearchQuery.getText().toString();
            if (!existing.isEmpty()) {
                runSearch(existing, false);
            }
        } else {
            searchBar.setVisibility(View.GONE);
            matchIndices.clear();
            currentMatchPos = -1;
            tvMatchCount.setText("0/0");
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etSearchQuery.getWindowToken(), 0);
        }
    }

    private void runSearch(String rawQuery, boolean jumpFirst) {
        matchIndices.clear();
        currentMatchPos = -1;

        String query = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        String codeText = etCode.getText().toString();

        if (query.isEmpty() || codeText.isEmpty()) {
            tvMatchCount.setText("0/0");
            return;
        }

        String lowerCode = codeText.toLowerCase(Locale.ROOT);
        int idx = 0;
        while ((idx = lowerCode.indexOf(query, idx)) != -1) {
            matchIndices.add(idx);
            idx += Math.max(1, query.length());
        }

        if (matchIndices.isEmpty()) {
            tvMatchCount.setText("0/0");
            return;
        }

        if (jumpFirst) {
            int cursorPos = Math.max(0, etCode.getSelectionStart());
            currentMatchPos = 0;
            for (int i = 0; i < matchIndices.size(); i++) {
                if (matchIndices.get(i) >= cursorPos) {
                    currentMatchPos = i;
                    break;
                }
            }
            highlightCurrentMatch(query.length());
        } else {
            tvMatchCount.setText("0/" + matchIndices.size());
        }
    }

    private void jumpToMatch(int delta) {
        if (matchIndices.isEmpty()) {
            runSearch(etSearchQuery.getText().toString(), true);
            return;
        }
        String query = etSearchQuery.getText().toString().trim();
        if (query.isEmpty()) return;

        int size = matchIndices.size();
        if (currentMatchPos < 0) {
            currentMatchPos = 0;
        } else {
            currentMatchPos = (currentMatchPos + delta + size) % size;
        }
        highlightCurrentMatch(query.length());
    }

    private void highlightCurrentMatch(int queryLen) {
        if (currentMatchPos < 0 || currentMatchPos >= matchIndices.size()) return;
        int start = matchIndices.get(currentMatchPos);
        int end = Math.min(etCode.getText().length(), start + queryLen);
        tvMatchCount.setText((currentMatchPos + 1) + "/" + matchIndices.size());

        etCode.requestFocus();
        etCode.setSelection(start, end);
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
