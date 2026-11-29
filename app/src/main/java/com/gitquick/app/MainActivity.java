package com.gitquick.app;

import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private PrefsManager prefs;
    private GitHubApi api;

    private TextView tvHeader, tvShareInfo;
    private Button btnActions, btnSelfUpdate, btnRefresh, btnToken, btnBack, btnPickFile, btnNewFromClipboard;
    private Button btnUploadShared, btnCancelShare;
    private LinearLayout shareBanner;
    private ProgressBar progressBar;
    private RecyclerView recyclerView;

    private String currentRepo = null;
    private String currentPath = "";

    private final List<RowData> rows = new ArrayList<>();
    private SimpleAdapter adapter;

    private final List<Uri> sharedUris = new ArrayList<>();
    private String sharedText = null;

    private final ActivityResultLauncher<String[]> filePicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null && currentRepo != null) {
                    uploadUriToCurrentFolder(uri);
                }
            });

    static class RowData {
        String icon, title, subtitle, type, path;
        RowData(String icon, String title, String subtitle, String type, String path) {
            this.icon = icon;
            this.title = title;
            this.subtitle = subtitle;
            this.type = type;
            this.path = path;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = new PrefsManager(this);

        tvHeader = findViewById(R.id.tvHeader);
        tvShareInfo = findViewById(R.id.tvShareInfo);
        btnActions = findViewById(R.id.btnActions);
        btnSelfUpdate = findViewById(R.id.btnSelfUpdate);
        btnRefresh = findViewById(R.id.btnRefresh);
        btnToken = findViewById(R.id.btnToken);
        btnBack = findViewById(R.id.btnBack);
        btnPickFile = findViewById(R.id.btnPickFile);
        btnNewFromClipboard = findViewById(R.id.btnNewFromClipboard);
        btnUploadShared = findViewById(R.id.btnUploadShared);
        btnCancelShare = findViewById(R.id.btnCancelShare);
        shareBanner = findViewById(R.id.shareBanner);
        progressBar = findViewById(R.id.progressBar);
        recyclerView = findViewById(R.id.recyclerView);

        adapter = new SimpleAdapter();
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.addItemDecoration(new DividerItemDecoration(this, DividerItemDecoration.VERTICAL));
        recyclerView.setAdapter(adapter);

        btnToken.setOnClickListener(v -> showTokenDialog());
        btnRefresh.setOnClickListener(v -> reloadCurrent());
        btnSelfUpdate.setOnClickListener(v -> startSelfUpdateFlow());
        btnBack.setOnClickListener(v -> goBackOneLevel());
        btnPickFile.setOnClickListener(v -> filePicker.launch(new String[]{"*/*"}));
        btnNewFromClipboard.setOnClickListener(v -> showNewFileFromClipboardDialog());

        btnActions.setOnClickListener(v -> {
            if (currentRepo == null) return;
            Intent i = new Intent(this, ActionsActivity.class);
            i.putExtra("repo", currentRepo);
            startActivity(i);
        });

        btnCancelShare.setOnClickListener(v -> clearSharedData());
        btnUploadShared.setOnClickListener(v -> uploadSharedData());

        handleIncomingIntent(getIntent());

        if (!prefs.hasToken()) {
            showTokenDialog();
        } else {
            api = new GitHubApi(prefs.getToken());
            String lastRepo = prefs.getLastRepo();
            if (!lastRepo.isEmpty()) {
                loadContents(lastRepo, "");
            } else {
                loadRepos();
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            sharedUris.clear();
            sharedText = null;
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                sharedUris.add(uri);
            } else {
                sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
            }
            updateShareBanner();
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            sharedUris.clear();
            sharedText = null;
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (uris != null) sharedUris.addAll(uris);
            updateShareBanner();
        }
    }

    private void updateShareBanner() {
        if (!sharedUris.isEmpty()) {
            shareBanner.setVisibility(View.VISIBLE);
            tvShareInfo.setText("Готово к загрузке файлов: " + sharedUris.size() + ". Открой нужную папку и нажми «Загрузить сюда».");
        } else if (sharedText != null && !sharedText.isEmpty()) {
            shareBanner.setVisibility(View.VISIBLE);
            tvShareInfo.setText("Получен текст (" + sharedText.length() + " симв.). Открой папку и нажми «Загрузить сюда».");
        } else {
            shareBanner.setVisibility(View.GONE);
        }
    }

    private void clearSharedData() {
        sharedUris.clear();
        sharedText = null;
        updateShareBanner();
    }

    private void uploadSharedData() {
        if (currentRepo == null) {
            Toast.makeText(this, "Сначала выбери репозиторий", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!sharedUris.isEmpty()) {
            uploadUriListSequentially(new ArrayList<>(sharedUris), 0);
        } else if (sharedText != null) {
            showSaveTextDialog(sharedText);
        }
    }

    private void uploadUriListSequentially(List<Uri> list, int index) {
        if (index >= list.size()) {
            clearSharedData();
            Toast.makeText(this, "Все файлы загружены!", Toast.LENGTH_SHORT).show();
            loadContents(currentRepo, currentPath);
            return;
        }
        Uri uri = list.get(index);
        String name = getFileName(uri);
        byte[] bytes = readUriBytes(uri);
        if (bytes == null) {
            Toast.makeText(this, "Не удалось прочитать " + name, Toast.LENGTH_SHORT).show();
            return;
        }
        String targetPath = currentPath.isEmpty() ? name : currentPath + "/" + name;
        setLoading(true);
        api.uploadFile(currentRepo, targetPath, bytes, null, "Upload " + name, new GitHubApi.Callback<String>() {
            @Override
            public void onSuccess(String result) {
                setLoading(false);
                uploadUriListSequentially(list, index + 1);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void uploadUriToCurrentFolder(Uri uri) {
        String name = getFileName(uri);
        byte[] bytes = readUriBytes(uri);
        if (bytes == null) {
            Toast.makeText(this, "Не удалось прочитать файл", Toast.LENGTH_SHORT).show();
            return;
        }
        String targetPath = currentPath.isEmpty() ? name : currentPath + "/" + name;
        setLoading(true);
        api.uploadFile(currentRepo, targetPath, bytes, null, "Upload " + name, new GitHubApi.Callback<String>() {
            @Override
            public void onSuccess(String result) {
                setLoading(false);
                Toast.makeText(MainActivity.this, "Загружено: " + name, Toast.LENGTH_SHORT).show();
                loadContents(currentRepo, currentPath);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showNewFileFromClipboardDialog() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        String clipText = "";
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (cs != null) clipText = cs.toString();
        }
        showSaveTextDialog(clipText);
    }

    private void showSaveTextDialog(String textToSave) {
        EditText etName = new EditText(this);
        etName.setHint("Например: MainActivity.java");
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        etName.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle("Создать / перезаписать файл")
                .setMessage("Содержимое: " + textToSave.length() + " символов")
                .setView(etName)
                .setPositiveButton("Закоммитить", (d, w) -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) return;
                    String targetPath = currentPath.isEmpty() ? name : currentPath + "/" + name;
                    setLoading(true);
                    api.uploadFile(currentRepo, targetPath, textToSave.getBytes(StandardCharsets.UTF_8),
                            null, "Save " + name, new GitHubApi.Callback<String>() {
                                @Override
                                public void onSuccess(String result) {
                                    setLoading(false);
                                    clearSharedData();
                                    Toast.makeText(MainActivity.this, "Сохранено: " + name, Toast.LENGTH_SHORT).show();
                                    loadContents(currentRepo, currentPath);
                                }

                                @Override
                                public void onError(String error) {
                                    setLoading(false);
                                    Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                                }
                            });
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showTokenDialog() {
        EditText et = new EditText(this);
        et.setHint("ghp_xxxxxxxxxxxx");
        et.setText(prefs.getToken());
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        et.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle("GitHub Personal Access Token")
                .setMessage("Создай Classic Token с правами 'repo' и 'workflow' в настройках GitHub.")
                .setView(et)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String t = et.getText().toString().trim();
                    if (!t.isEmpty()) {
                        prefs.saveToken(t);
                        api = new GitHubApi(t);
                        currentRepo = null;
                        currentPath = "";
                        loadRepos();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // --- Самообновление GitQuick ---
    private void startSelfUpdateFlow() {
        if (api == null) {
            showTokenDialog();
            return;
        }
        String selfRepo = prefs.getSelfRepo();
        if (!selfRepo.isEmpty()) {
            checkSelfUpdateInRepo(selfRepo);
            return;
        }

        setLoading(true);
        api.getRepos(new GitHubApi.Callback<List<GitHubApi.RepoItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.RepoItem> list) {
                setLoading(false);
                if (list.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Репозитории не найдены", Toast.LENGTH_SHORT).show();
                    return;
                }
                for (GitHubApi.RepoItem r : list) {
                    if (r.fullName.toLowerCase().endsWith("/gitquick")) {
                        prefs.saveSelfRepo(r.fullName);
                        checkSelfUpdateInRepo(r.fullName);
                        return;
                    }
                }
                String[] names = new String[list.size()];
                for (int i = 0; i < list.size(); i++) names[i] = list.get(i).fullName;
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Укажи репозиторий GitQuick")
                        .setItems(names, (d, which) -> {
                            prefs.saveSelfRepo(names[which]);
                            checkSelfUpdateInRepo(names[which]);
                        })
                        .show();
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void checkSelfUpdateInRepo(String selfRepo) {
        setLoading(true);
        api.getWorkflowRuns(selfRepo, new GitHubApi.Callback<List<GitHubApi.WorkflowRun>>() {
            @Override
            public void onSuccess(List<GitHubApi.WorkflowRun> runs) {
                setLoading(false);
                GitHubApi.WorkflowRun latestSuccess = null;
                for (GitHubApi.WorkflowRun r : runs) {
                    if ("completed".equals(r.status) && "success".equals(r.conclusion)) {
                        latestSuccess = r;
                        break;
                    }
                }
                if (latestSuccess == null) {
                    Toast.makeText(MainActivity.this, "Нет успешных сборок в " + selfRepo, Toast.LENGTH_LONG).show();
                    return;
                }

                final GitHubApi.WorkflowRun targetRun = latestSuccess;
                boolean alreadyInstalled = (prefs.getInstalledRunId() == targetRun.id);
                String statusText = alreadyInstalled
                        ? "У тебя уже установлена самая свежая сборка.\n\n"
                        : "Доступна новая сборка!\n\n";

                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Обновление GitQuick")
                        .setMessage(statusText + "Коммит: " + targetRun.commitMsg + "\nID сборки: #" + targetRun.id)
                        .setPositiveButton(alreadyInstalled ? "Переустановить" : "Обновить сейчас",
                                (d, w) -> downloadAndInstallSelfUpdate(selfRepo, targetRun.id))
                        .setNeutralButton("Сменить репо", (d, w) -> {
                            prefs.saveSelfRepo("");
                            startSelfUpdateFlow();
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void downloadAndInstallSelfUpdate(String selfRepo, long runId) {
        setLoading(true);
        api.getArtifacts(selfRepo, runId, new GitHubApi.Callback<List<GitHubApi.ArtifactItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.ArtifactItem> artifacts) {
                if (artifacts.isEmpty()) {
                    setLoading(false);
                    Toast.makeText(MainActivity.this, "APK-артефакт не найден", Toast.LENGTH_SHORT).show();
                    return;
                }
                GitHubApi.ArtifactItem art = artifacts.get(0);
                File zipFile = new File(getCacheDir(), "self_update.zip");
                api.downloadArtifact(art.downloadUrl, zipFile, new GitHubApi.Callback<File>() {
                    @Override
                    public void onSuccess(File file) {
                        setLoading(false);
                        if (ApkInstaller.installFromZip(MainActivity.this, file)) {
                            prefs.saveInstalledRunId(runId);
                        }
                    }

                    @Override
                    public void onError(String error) {
                        setLoading(false);
                        Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                    }
                });
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void reloadCurrent() {
        if (api == null) return;
        if (currentRepo == null) loadRepos();
        else loadContents(currentRepo, currentPath);
    }

    private void loadRepos() {
        currentRepo = null;
        currentPath = "";
        prefs.saveLastRepo("");
        updateUiState();
        setLoading(true);
        api.getRepos(new GitHubApi.Callback<List<GitHubApi.RepoItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.RepoItem> result) {
                setLoading(false);
                rows.clear();
                for (GitHubApi.RepoItem r : result) {
                    rows.add(new RowData(r.isPrivate ? "🔒" : "📦", r.fullName, "ветка: " + r.defaultBranch, "repo", r.fullName));
                }
                adapter.notifyDataSetChanged();
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void loadContents(String repo, String path) {
        currentRepo = repo;
        currentPath = path;
        prefs.saveLastRepo(repo);
        if (repo.toLowerCase().endsWith("/gitquick") && prefs.getSelfRepo().isEmpty()) {
            prefs.saveSelfRepo(repo);
        }
        updateUiState();
        setLoading(true);
        api.getContents(repo, path, new GitHubApi.Callback<List<GitHubApi.ContentItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.ContentItem> result) {
                setLoading(false);
                rows.clear();
                for (GitHubApi.ContentItem c : result) {
                    boolean isDir = "dir".equals(c.type);
                    String sub = isDir ? "папка" : (c.size + " Б");
                    rows.add(new RowData(isDir ? "📁" : "📄", c.name, sub, c.type, c.path));
                }
                adapter.notifyDataSetChanged();
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                // Если сохранённый репо удалён или недоступен — возвращаемся к списку
                if (path.isEmpty()) {
                    loadRepos();
                }
            }
        });
    }

    private void goBackOneLevel() {
        if (currentRepo == null) return;
        if (currentPath.isEmpty()) {
            loadRepos();
        } else {
            int idx = currentPath.lastIndexOf('/');
            String parent = idx > 0 ? currentPath.substring(0, idx) : "";
            loadContents(currentRepo, parent);
        }
    }

    private void updateUiState() {
        boolean inRepo = currentRepo != null;
        tvHeader.setText(inRepo ? (currentPath.isEmpty() ? currentRepo : currentRepo + "/" + currentPath) : "Репозитории");
        btnActions.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        btnBack.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        btnPickFile.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        btnNewFromClipboard.setVisibility(inRepo ? View.VISIBLE : View.GONE);
    }

    private void setLoading(boolean loading) {
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    private String getFileName(Uri uri) {
        String name = "file.txt";
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Exception ignored) {}
        return name;
    }

    private byte[] readUriBytes(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) return null;
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    class SimpleAdapter extends RecyclerView.Adapter<SimpleAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            TextView tvIcon, tvTitle, tvSubtitle;
            VH(View v) {
                super(v);
                tvIcon = v.findViewById(R.id.tvIcon);
                tvTitle = v.findViewById(R.id.tvTitle);
                tvSubtitle = v.findViewById(R.id.tvSubtitle);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_row, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            RowData item = rows.get(pos);
            h.tvIcon.setText(item.icon);
            h.tvTitle.setText(item.title);
            h.tvSubtitle.setText(item.subtitle);
            h.tvSubtitle.setVisibility(View.VISIBLE);

            h.itemView.setOnClickListener(v -> {
                if ("repo".equals(item.type)) {
                    loadContents(item.path, "");
                } else if ("dir".equals(item.type)) {
                    loadContents(currentRepo, item.path);
                } else {
                    Intent i = new Intent(MainActivity.this, EditorActivity.class);
                    i.putExtra("repo", currentRepo);
                    i.putExtra("path", item.path);
                    startActivity(i);
                }
            });
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }
}
