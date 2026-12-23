package com.gitquick.app;

import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.Layout;
import android.text.Spannable;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class EditorActivity extends AppCompatActivity {

    private static final float[] FONT_SIZES = {11f, 12f, 14f};
    private static final float MIN_FONT_SIZE = 7f;
    private static final float MAX_FONT_SIZE = 24f;
    private static final int COLOR_ALL_MATCHES = Color.parseColor("#55FACC15");
    private static final int COLOR_ACTIVE_MATCH = Color.parseColor("#E6F59E0B");

    private GitHubApi api;
    private String repo, path, currentSha;

    private TextView tvFilePath, tvMatchCount, tvLineNumbers;
    private EditText etCode, etSearchQuery, etReplaceQuery;
    private ScrollView svEditor;
    private HorizontalScrollView hsvCode;
    private LinearLayout searchBar;
    private ProgressBar progressBar;
    private Button btnBackEditor, btnFontSize, btnUndoPaste, btnSearchToggle, btnReplaceClipboard, btnSave;
    private Button btnPrevMatch, btnNextMatch, btnCloseSearch, btnReplaceOne, btnReplaceAll;

    private ScaleGestureDetector scaleDetector;
    private float currentFontSizeSp = 12f;
    private boolean isPinching = false;

    private final List<Integer> matchIndices = new ArrayList<>();
    private final List<BackgroundColorSpan> activeSpans = new ArrayList<>();
    private int currentMatchPos = -1;
    private int lastQueryLen = 0;
    private int fontSizeIndex = 1;
    private int lastLineCount = -1;
    private String previousBeforeClipboard = null;
    private boolean closingSearch = false;

    private int dragAnchorLine = -1;
    private int lastDraggedLine = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_editor);

        repo = getIntent().getStringExtra("repo");
        path = getIntent().getStringExtra("path");
        api = new GitHubApi(new PrefsManager(this).getToken());

        tvFilePath = findViewById(R.id.tvFilePath);
        tvMatchCount = findViewById(R.id.tvMatchCount);
        tvLineNumbers = findViewById(R.id.tvLineNumbers);
        svEditor = findViewById(R.id.svEditor);
        hsvCode = findViewById(R.id.hsvCode);
        etCode = findViewById(R.id.etCode);
        etSearchQuery = findViewById(R.id.etSearchQuery);
        etReplaceQuery = findViewById(R.id.etReplaceQuery);
        searchBar = findViewById(R.id.searchBar);
        progressBar = findViewById(R.id.progressBar);
        btnBackEditor = findViewById(R.id.btnBackEditor);
        btnFontSize = findViewById(R.id.btnFontSize);
        btnUndoPaste = findViewById(R.id.btnUndoPaste);
        btnSearchToggle = findViewById(R.id.btnSearchToggle);
        btnReplaceClipboard = findViewById(R.id.btnReplaceClipboard);
        btnSave = findViewById(R.id.btnSave);
        btnPrevMatch = findViewById(R.id.btnPrevMatch);
        btnNextMatch = findViewById(R.id.btnNextMatch);
        btnCloseSearch = findViewById(R.id.btnCloseSearch);
        btnReplaceOne = findViewById(R.id.btnReplaceOne);
        btnReplaceAll = findViewById(R.id.btnReplaceAll);

        tvFilePath.setText(path);
        etCode.setHorizontallyScrolling(true);
        currentFontSizeSp = FONT_SIZES[fontSizeIndex];
        applyFontSize(currentFontSizeSp);

        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float newSize = currentFontSizeSp * detector.getScaleFactor();
                newSize = Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, newSize));
                if (Math.abs(newSize - currentFontSizeSp) >= 0.15f) {
                    currentFontSizeSp = newSize;
                    applyFontSize(currentFontSizeSp);
                }
                return true;
            }
        });

        etCode.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                updateLineNumbers(s);
            }
        });
        updateLineNumbers(etCode.getText());
        setupLineNumberSelection();

        btnBackEditor.setOnClickListener(v -> finish());

        btnFontSize.setOnClickListener(v -> {
            fontSizeIndex = (fontSizeIndex + 1) % FONT_SIZES.length;
            currentFontSizeSp = FONT_SIZES[fontSizeIndex];
            applyFontSize(currentFontSizeSp);
            Toast.makeText(this, "Шрифт: " + (int) currentFontSizeSp + "sp", Toast.LENGTH_SHORT).show();
        });

        btnUndoPaste.setOnClickListener(v -> {
            if (previousBeforeClipboard != null) {
                etCode.setText(previousBeforeClipboard);
                previousBeforeClipboard = null;
                btnUndoPaste.setVisibility(View.GONE);
                Toast.makeText(this, "Изменение отменено", Toast.LENGTH_SHORT).show();
            }
        });

        btnSearchToggle.setOnClickListener(v -> toggleSearchBar(true));
        btnCloseSearch.setOnClickListener(v -> toggleSearchBar(false));
        btnNextMatch.setOnClickListener(v -> jumpToMatch(1));
        btnPrevMatch.setOnClickListener(v -> jumpToMatch(-1));
        btnReplaceOne.setOnClickListener(v -> replaceCurrentMatch());
        btnReplaceAll.setOnClickListener(v -> replaceAllMatches());
        btnReplaceClipboard.setOnClickListener(v -> confirmReplaceFromClipboard());
        btnSave.setOnClickListener(v -> saveFile());

        etSearchQuery.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (closingSearch) return;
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

        etReplaceQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                replaceCurrentMatch();
                return true;
            }
            return false;
        });

        loadFile();
    }

    private void setupLineNumberSelection() {
        tvLineNumbers.setOnTouchListener((v, event) -> {
            Layout layout = tvLineNumbers.getLayout();
            if (layout == null) return false;

            int action = event.getActionMasked();
            int y = (int) event.getY() - tvLineNumbers.getTotalPaddingTop() + tvLineNumbers.getScrollY();
            int line = layout.getLineForVertical(Math.max(0, y));

            if (action == MotionEvent.ACTION_DOWN) {
                if (svEditor != null) {
                    svEditor.requestDisallowInterceptTouchEvent(true);
                }
                dragAnchorLine = line;
                lastDraggedLine = line;
                selectLineRange(dragAnchorLine, line);
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (dragAnchorLine >= 0 && line != lastDraggedLine) {
                    lastDraggedLine = line;
                    selectLineRange(dragAnchorLine, line);
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (svEditor != null) {
                    svEditor.requestDisallowInterceptTouchEvent(false);
                }
                dragAnchorLine = -1;
                lastDraggedLine = -1;
                return true;
            }
            return false;
        });
    }

    private void selectLineRange(int lineA, int lineB) {
        CharSequence text = etCode.getText();
        if (text == null) return;

        int startLine = Math.min(lineA, lineB);
        int endLine = Math.max(lineA, lineB);
        if (startLine < 0) startLine = 0;

        int len = text.length();
        int currentLine = 0;
        int selStart = -1;
        int selEnd = len;

        if (startLine == 0) {
            selStart = 0;
        }

        for (int i = 0; i < len; i++) {
            if (text.charAt(i) == '\n') {
                if (currentLine == endLine) {
                    selEnd = i;
                    break;
                }
                currentLine++;
                if (currentLine == startLine) {
                    selStart = i + 1;
                }
            }
        }

        if (selStart < 0) {
            selStart = len;
        }
        if (selEnd < selStart) {
            selEnd = selStart;
        }

        etCode.requestFocus();
        etCode.setSelection(selStart, selEnd);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (scaleDetector != null && svEditor != null) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                isPinching = false;
            }

            if (ev.getPointerCount() >= 2 && !isPinching) {
                isPinching = true;
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }

            if (isPinching) {
                scaleDetector.onTouchEvent(ev);
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    isPinching = false;
                }
                return true;
            }

            scaleDetector.onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    private void applyFontSize(float sizeSp) {
        etCode.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tvLineNumbers.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
    }

    private void updateLineNumbers(CharSequence text) {
        int lines = 1;
        if (text != null) {
            int len = text.length();
            for (int i = 0; i < len; i++) {
                if (text.charAt(i) == '\n') {
                    lines++;
                }
            }
        }
        if (lines == lastLineCount) return;
        lastLineCount = lines;

        StringBuilder sb = new StringBuilder(lines * 5);
        for (int i = 1; i <= lines; i++) {
            sb.append(i);
            if (i < lines) sb.append('\n');
        }
        tvLineNumbers.setText(sb.toString());
    }

    private void clearHighlights() {
        Editable editable = etCode.getEditableText();
        if (editable != null) {
            for (BackgroundColorSpan span : activeSpans) {
                editable.removeSpan(span);
            }
        }
        activeSpans.clear();
    }

    private void toggleSearchBar(boolean show) {
        if (show) {
            closingSearch = false;
            searchBar.setVisibility(View.VISIBLE);
            etSearchQuery.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(etSearchQuery, InputMethodManager.SHOW_IMPLICIT);
            String existing = etSearchQuery.getText().toString();
            if (!existing.isEmpty()) {
                runSearch(existing, true);
            }
        } else {
            closingSearch = true;
            etSearchQuery.setText("");
            etReplaceQuery.setText("");
            searchBar.setVisibility(View.GONE);
            clearHighlights();
            matchIndices.clear();
            currentMatchPos = -1;
            lastQueryLen = 0;
            tvMatchCount.setText("0/0");
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(etSearchQuery.getWindowToken(), 0);
                imm.hideSoftInputFromWindow(etReplaceQuery.getWindowToken(), 0);
            }
            etSearchQuery.clearFocus();
            etReplaceQuery.clearFocus();
            closingSearch = false;
        }
    }

    private void runSearch(String rawQuery, boolean jumpFirst) {
        clearHighlights();
        matchIndices.clear();
        currentMatchPos = -1;

        String query = rawQuery == null ? "" : rawQuery.toLowerCase(Locale.ROOT);
        String codeText = etCode.getText().toString();
        lastQueryLen = query.length();

        if (query.isEmpty() || codeText.isEmpty()) {
            tvMatchCount.setText("0/0");
            return;
        }

        String lowerCode = codeText.toLowerCase(Locale.ROOT);
        int idx = 0;
        while ((idx = lowerCode.indexOf(query, idx)) != -1) {
            matchIndices.add(idx);
            idx += query.length();
        }

        if (matchIndices.isEmpty()) {
            tvMatchCount.setText("0/0");
            return;
        }

        currentMatchPos = jumpFirst ? 0 : -1;
        applyHighlights();
        if (jumpFirst) {
            scrollToMatch(currentMatchPos);
            tvMatchCount.setText((currentMatchPos + 1) + "/" + matchIndices.size());
        } else {
            tvMatchCount.setText("0/" + matchIndices.size());
        }
    }

    private void replaceCurrentMatch() {
        String query = etSearchQuery.getText().toString();
        if (query.isEmpty()) {
            Toast.makeText(this, "Введите текст для поиска", Toast.LENGTH_SHORT).show();
            return;
        }
        if (matchIndices.isEmpty() || currentMatchPos < 0 || currentMatchPos >= matchIndices.size()) {
            runSearch(query, true);
            if (matchIndices.isEmpty()) {
                Toast.makeText(this, "Совпадений не найдено", Toast.LENGTH_SHORT).show();
                return;
            }
        }

        Editable editable = etCode.getEditableText();
        if (editable == null) return;

        int start = matchIndices.get(currentMatchPos);
        int end = start + lastQueryLen;
        if (start < 0 || end > editable.length()) {
            runSearch(query, true);
            return;
        }

        String replacement = etReplaceQuery.getText().toString();
        previousBeforeClipboard = etCode.getText().toString();
        btnUndoPaste.setVisibility(View.VISIBLE);

        int prevPos = currentMatchPos;
        clearHighlights();
        editable.replace(start, end, replacement);

        runSearch(query, false);
        if (!matchIndices.isEmpty()) {
            currentMatchPos = Math.min(prevPos, matchIndices.size() - 1);
            applyHighlights();
            scrollToMatch(currentMatchPos);
            tvMatchCount.setText((currentMatchPos + 1) + "/" + matchIndices.size());
        }
        btnReplaceOne.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
    }

    private void replaceAllMatches() {
        String query = etSearchQuery.getText().toString();
        if (query.isEmpty()) {
            Toast.makeText(this, "Введите текст для поиска", Toast.LENGTH_SHORT).show();
            return;
        }

        String codeText = etCode.getText().toString();
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        String lowerCode = codeText.toLowerCase(Locale.ROOT);

        int idx = lowerCode.indexOf(lowerQuery, 0);
        if (idx == -1) {
            Toast.makeText(this, "Совпадений не найдено", Toast.LENGTH_SHORT).show();
            return;
        }

        String replacement = etReplaceQuery.getText().toString();
        StringBuilder sb = new StringBuilder(codeText.length());
        int lastPos = 0;
        int count = 0;

        while (idx != -1) {
            sb.append(codeText, lastPos, idx);
            sb.append(replacement);
            lastPos = idx + query.length();
            count++;
            idx = lowerCode.indexOf(lowerQuery, lastPos);
        }
        sb.append(codeText, lastPos, codeText.length());

        previousBeforeClipboard = codeText;
        btnUndoPaste.setVisibility(View.VISIBLE);

        clearHighlights();
        etCode.setText(sb.toString());
        runSearch(query, false);
        btnReplaceAll.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        Toast.makeText(this, "Заменено совпадений: " + count, Toast.LENGTH_SHORT).show();
    }

    private void jumpToMatch(int delta) {
        if (matchIndices.isEmpty()) {
            runSearch(etSearchQuery.getText().toString(), true);
            return;
        }
        String query = etSearchQuery.getText().toString();
        if (query.isEmpty()) return;
        lastQueryLen = query.length();

        int size = matchIndices.size();
        currentMatchPos = (currentMatchPos < 0) ? 0 : (currentMatchPos + delta + size) % size;
        applyHighlights();
        scrollToMatch(currentMatchPos);
        tvMatchCount.setText((currentMatchPos + 1) + "/" + matchIndices.size());
    }

    private void applyHighlights() {
        clearHighlights();
        Editable editable = etCode.getEditableText();
        if (editable == null || lastQueryLen <= 0) return;

        int maxLen = editable.length();
        for (int i = 0; i < matchIndices.size(); i++) {
            int start = Math.max(0, Math.min(matchIndices.get(i), maxLen));
            int end = Math.max(start, Math.min(start + lastQueryLen, maxLen));
            if (end > start) {
                int color = (i == currentMatchPos) ? COLOR_ACTIVE_MATCH : COLOR_ALL_MATCHES;
                BackgroundColorSpan span = new BackgroundColorSpan(color);
                editable.setSpan(span, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                activeSpans.add(span);
            }
        }
    }

    private void scrollToMatch(int index) {
        if (index < 0 || index >= matchIndices.size()) return;
        final int offset = Math.max(0, Math.min(matchIndices.get(index), etCode.getText().length()));
        etCode.post(() -> {
            Layout layout = etCode.getLayout();
            if (layout == null) return;
            int line = layout.getLineForOffset(offset);
            int y = layout.getLineTop(line) - svEditor.getHeight() / 3;
            svEditor.scrollTo(0, Math.max(0, y));

            float x = layout.getPrimaryHorizontal(offset);
            hsvCode.scrollTo(Math.max(0, (int) x - hsvCode.getWidth() / 4), 0);
        });
    }

    private void loadFile() {
        setLoading(true);
        api.getFileContent(repo, path, new GitHubApi.Callback<GitHubApi.FileData>() {
            @Override
            public void onSuccess(GitHubApi.FileData result) {
                setLoading(false);
                currentSha = result.sha;
                etCode.setText(result.text);
                previousBeforeClipboard = null;
                btnUndoPaste.setVisibility(View.GONE);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(EditorActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private int countLines(String s) {
        if (s == null || s.isEmpty()) return 0;
        return s.split("\n", -1).length;
    }

    private String previewSnippet(String s) {
        if (s == null) return "";
        String clean = s.trim();
        if (clean.length() > 140) {
            return clean.substring(0, 140) + "...";
        }
        return clean;
    }

    private void confirmReplaceFromClipboard() {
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

        final String oldText = etCode.getText().toString();
        final String newText = cs.toString();

        String info = "БЫЛО: " + countLines(oldText) + " строк (" + oldText.length() + " симв.)\n"
                + "СТАЛО: " + countLines(newText) + " строк (" + newText.length() + " симв.)\n\n"
                + "Начало нового текста:\n" + previewSnippet(newText);

        new AlertDialog.Builder(this)
                .setTitle("Сравнение перед заменой")
                .setMessage(info)
                .setPositiveButton("Заменить", (d, w) -> {
                    previousBeforeClipboard = oldText;
                    etCode.setText(newText);
                    btnUndoPaste.setVisibility(View.VISIBLE);
                    Toast.makeText(this, "Текст заменён (можно отменить кнопкой ↶)", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void saveFile() {
        byte[] bytes = etCode.getText().toString().getBytes(StandardCharsets.UTF_8);
        setLoading(true);
        api.uploadFile(repo, path, bytes, currentSha, "Update " + path, new GitHubApi.Callback<String>() {
            @Override
            public void onSuccess(String newSha) {
                setLoading(false);
                if (!newSha.isEmpty()) currentSha = newSha;
                previousBeforeClipboard = null;
                btnUndoPaste.setVisibility(View.GONE);
                etCode.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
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