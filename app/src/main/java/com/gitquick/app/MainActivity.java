package com.gitquick.app;

import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends AppCompatActivity {

    private PrefsManager prefs;
    private GitHubApi api;

    private DrawerLayout drawerLayout;
    private TextView tvHeader, tvShareInfo, tvTreeTitle, tvBuildStatus;
    private EditText etSearchRepo;
    private Button btnMenu, btnTheme, btnSelfUpdate, btnRefresh, btnToken, btnBack, btnPickFile, btnCreate, btnAllRepos;
    private Button btnUploadShared, btnCancelShare;
    private LinearLayout shareBanner, layoutBuildStatus;
    private ProgressBar progressBar, pbBuild;
    private RecyclerView recyclerView, recyclerTree;

    private String currentRepo = null;
    private String currentPath = "";

    private final List<GitHubApi.RepoItem> allRepos = new ArrayList<>();
    private final List<RowData> rows = new ArrayList<>();
    private SimpleAdapter adapter;

    private final List<String> treeFolders = new ArrayList<>();
    private TreeAdapter treeAdapter;

    private final List<Uri> sharedUris = new ArrayList<>();
    private String sharedText = null;

    private final Handler buildHandler = new Handler(Looper.getMainLooper());
    private final Runnable buildPollRunnable = this::checkBuildStatus;

    private final ActivityResultLauncher<String[]> multiFilePicker =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> {
                if (uris != null && !uris.isEmpty() && currentRepo != null) {
                    handlePickedUris(uris, false);
                }
            });

    static class RowData {
        String badge, title, subtitle, type, path, sha;
        int badgeColor;
        boolean pinned;

        RowData(String badge, int badgeColor, String title, String subtitle, String type, String path, String sha, boolean pinned) {
            this.badge = badge;
            this.badgeColor = badgeColor;
            this.title = title;
            this.subtitle = subtitle;
            this.type = type;
            this.path = path;
            this.sha = sha;
            this.pinned = pinned;
        }
    }

    static class ZipFileItem {
        String relativePath;
        byte[] bytes;
        ZipFileItem(String relativePath, byte[] bytes) {
            this.relativePath = relativePath;
            this.bytes = bytes;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new PrefsManager(this);
        applySavedTheme();

        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        drawerLayout = findViewById(R.id.drawerLayout);
        tvHeader = findViewById(R.id.tvHeader);
        tvShareInfo = findViewById(R.id.tvShareInfo);
        tvTreeTitle = findViewById(R.id.tvTreeTitle);
        tvBuildStatus = findViewById(R.id.tvBuildStatus);
        etSearchRepo = findViewById(R.id.etSearchRepo);
        btnMenu = findViewById(R.id.btnMenu);
        btnTheme = findViewById(R.id.btnTheme);
        btnSelfUpdate = findViewById(R.id.btnSelfUpdate);
        btnRefresh = findViewById(R.id.btnRefresh);
        btnToken = findViewById(R.id.btnToken);
        btnBack = findViewById(R.id.btnBack);
        btnPickFile = findViewById(R.id.btnPickFile);
        btnCreate = findViewById(R.id.btnCreate);
        btnAllRepos = findViewById(R.id.btnAllRepos);
        btnUploadShared = findViewById(R.id.btnUploadShared);
        btnCancelShare = findViewById(R.id.btnCancelShare);
        shareBanner = findViewById(R.id.shareBanner);
        layoutBuildStatus = findViewById(R.id.layoutBuildStatus);
        progressBar = findViewById(R.id.progressBar);
        pbBuild = findViewById(R.id.pbBuild);
        recyclerView = findViewById(R.id.recyclerView);
        recyclerTree = findViewById(R.id.recyclerTree);

        adapter = new SimpleAdapter();
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);

        treeAdapter = new TreeAdapter();
        recyclerTree.setLayoutManager(new LinearLayoutManager(this));
        recyclerTree.setAdapter(treeAdapter);

        btnMenu.setOnClickListener(v -> drawerLayout.openDrawer(GravityCompat.START));
        btnAllRepos.setOnClickListener(v -> {
            drawerLayout.closeDrawer(GravityCompat.START);
            loadRepos();
        });
        btnTheme.setOnClickListener(v -> toggleTheme());
        btnToken.setOnClickListener(v -> showTokenDialog());
        btnRefresh.setOnClickListener(v -> reloadCurrent());
        btnSelfUpdate.setOnClickListener(v -> startSelfUpdateFlow());
        btnBack.setOnClickListener(v -> goBackOneLevel());
        btnPickFile.setOnClickListener(v -> multiFilePicker.launch(new String[]{"*/*"}));
        btnCreate.setOnClickListener(v -> showCreateMenuDialog());

        etSearchRepo.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (currentRepo == null) {
                    renderRepoList(s.toString());
                }
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        layoutBuildStatus.setOnClickListener(v -> {
            if (currentRepo == null) return;
            Intent i = new Intent(this, ActionsActivity.class);
            i.putExtra("repo", currentRepo);
            startActivity(i);
        });

        btnCancelShare.setOnClickListener(v -> clearSharedData());
        btnUploadShared.setOnClickListener(v -> uploadSharedData());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START);
                } else if (currentRepo != null) {
                    goBackOneLevel();
                } else {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Выход")
                            .setMessage("Закрыть GitQuick?")
                            .setPositiveButton("Выйти", (d, w) -> finish())
                            .setNegativeButton("Отмена", null)
                            .show();
                }
            }
        });

        handleIncomingIntent(getIntent());

        if (!prefs.hasToken()) {
            showTokenDialog();
        } else {
            api = new GitHubApi(prefs.getToken());
            String lastRepo = prefs.getLastRepo();
            if (!lastRepo.isEmpty()) {
                openRepository(lastRepo);
            } else {
                loadRepos();
            }
        }
    }

    private void applySavedTheme() {
        int mode = prefs.getThemeMode();
        int target = (mode == 1)
                ? AppCompatDelegate.MODE_NIGHT_NO
                : AppCompatDelegate.MODE_NIGHT_YES;
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target);
        }
    }

    private void toggleTheme() {
        int next = (prefs.getThemeMode() == 1) ? 2 : 1;
        prefs.saveThemeMode(next);
        AppCompatDelegate.setDefaultNightMode(
                next == 1 ? AppCompatDelegate.MODE_NIGHT_NO : AppCompatDelegate.MODE_NIGHT_YES
        );
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (api != null && currentRepo != null) {
            scheduleBuildCheck(1500);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        buildHandler.removeCallbacks(buildPollRunnable);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void openRepository(String repo) {
        currentRepo = repo;
        tvTreeTitle.setText(repo);
        loadContents(repo, "");
        loadFolderTree(repo);
        scheduleBuildCheck(300);
    }

    private void loadFolderTree(String repo) {
        if (api == null || repo == null) return;
        api.getRepoFolders(repo, new GitHubApi.Callback<List<String>>() {
            @Override
            public void onSuccess(List<String> result) {
                treeFolders.clear();
                treeFolders.add("");
                treeFolders.addAll(result);
                treeAdapter.notifyDataSetChanged();
            }

            @Override
            public void onError(String error) {}
        });
    }

    private void scheduleBuildCheck(long delayMs) {
        buildHandler.removeCallbacks(buildPollRunnable);
        buildHandler.postDelayed(buildPollRunnable, delayMs);
    }

    private void checkBuildStatus() {
        if (api == null || currentRepo == null) return;
        final String targetRepo = currentRepo;
        api.getWorkflowRuns(targetRepo, new GitHubApi.Callback<List<GitHubApi.WorkflowRun>>() {
            @Override
            public void onSuccess(List<GitHubApi.WorkflowRun> runs) {
                if (!targetRepo.equals(currentRepo)) return;
                if (runs.isEmpty()) {
                    pbBuild.setVisibility(View.GONE);
                    tvBuildStatus.setText("Actions");
                    return;
                }
                GitHubApi.WorkflowRun latest = runs.get(0);
                if (!"completed".equals(latest.status)) {
                    pbBuild.setVisibility(View.VISIBLE);
                    tvBuildStatus.setText("Build");
                    scheduleBuildCheck(5000);
                } else if ("success".equals(latest.conclusion)) {
                    pbBuild.setVisibility(View.GONE);
                    tvBuildStatus.setText("✅ APK");
                } else {
                    pbBuild.setVisibility(View.GONE);
                    tvBuildStatus.setText("❌ Ошибка");
                }
            }

            @Override
            public void onError(String error) {
                pbBuild.setVisibility(View.GONE);
            }
        });
    }

    // --- Контекстное меню для файлов и папок (Изменить / Переименовать / Удалить) ---
    private void showFileActionsDialog(RowData item) {
        String[] options = {"✏️ Изменить", "📝 Переименовать", "🗑️ Удалить"};
        new AlertDialog.Builder(this)
                .setTitle(item.title)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        Intent i = new Intent(MainActivity.this, EditorActivity.class);
                        i.putExtra("repo", currentRepo);
                        i.putExtra("path", item.path);
                        startActivity(i);
                    } else if (which == 1) {
                        showRenameFileDialog(item);
                    } else if (which == 2) {
                        confirmDeleteFile(item);
                    }
                })
                .show();
    }

    private void showRenameFileDialog(RowData item) {
        EditText et = new EditText(this);
        et.setText(item.title);
        et.setSelection(item.title.length());
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        et.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle("Переименовать файл")
                .setView(et)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String newName = et.getText().toString().trim();
                    if (newName.isEmpty() || newName.equals(item.title)) return;
                    int slash = item.path.lastIndexOf('/');
                    String parent = slash >= 0 ? item.path.substring(0, slash + 1) : "";
                    String newPath = parent + newName;

                    setLoading(true);
                    api.renameFile(currentRepo, item.path, newPath, new GitHubApi.Callback<Void>() {
                        @Override
                        public void onSuccess(Void result) {
                            setLoading(false);
                            Toast.makeText(MainActivity.this, "Переименовано в " + newName, Toast.LENGTH_SHORT).show();
                            loadContents(currentRepo, currentPath);
                            scheduleBuildCheck(2500);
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

    private void confirmDeleteFile(RowData item) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить файл?")
                .setMessage(item.path)
                .setPositiveButton("Удалить", (d, w) -> {
                    setLoading(true);
                    api.deleteFile(currentRepo, item.path, item.sha, "Delete " + item.title, new GitHubApi.Callback<Void>() {
                        @Override
                        public void onSuccess(Void result) {
                            setLoading(false);
                            Toast.makeText(MainActivity.this, "Удалено: " + item.title, Toast.LENGTH_SHORT).show();
                            loadContents(currentRepo, currentPath);
                            loadFolderTree(currentRepo);
                            scheduleBuildCheck(2500);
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

    private void showFolderActionsDialog(String folderPath) {
        if (folderPath == null || folderPath.isEmpty()) return;
        int idx = folderPath.lastIndexOf('/');
        String folderName = idx >= 0 ? folderPath.substring(idx + 1) : folderPath;

        String[] options = {"📝 Переименовать папку", "🗑️ Удалить папку"};
        new AlertDialog.Builder(this)
                .setTitle("Папка: " + folderName)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        showRenameFolderDialog(folderPath, folderName);
                    } else if (which == 1) {
                        confirmDeleteFolder(folderPath, folderName);
                    }
                })
                .show();
    }

    private void showRenameFolderDialog(String oldFolderPath, String oldName) {
        EditText et = new EditText(this);
        et.setText(oldName);
        et.setSelection(oldName.length());
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        et.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle("Переименовать папку")
                .setView(et)
                .setPositiveButton("Переименовать", (d, w) -> {
                    String newName = et.getText().toString().trim().replaceAll("^/+|/+$", "");
                    if (newName.isEmpty() || newName.equals(oldName)) return;
                    int slash = oldFolderPath.lastIndexOf('/');
                    String parent = slash >= 0 ? oldFolderPath.substring(0, slash + 1) : "";
                    String newFolderPath = parent + newName;

                    setLoading(true);
                    api.getFolderFiles(currentRepo, oldFolderPath, new GitHubApi.Callback<List<GitHubApi.ContentItem>>() {
                        @Override
                        public void onSuccess(List<GitHubApi.ContentItem> files) {
                            if (files.isEmpty()) {
                                setLoading(false);
                                Toast.makeText(MainActivity.this, "Папка пуста", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            renameFolderFilesSequentially(files, 0, oldFolderPath, newFolderPath);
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

    private void renameFolderFilesSequentially(List<GitHubApi.ContentItem> files, int index, String oldPrefix, String newPrefix) {
        if (index >= files.size()) {
            setLoading(false);
            Toast.makeText(this, "Папка переименована", Toast.LENGTH_SHORT).show();
            if (currentPath.equals(oldPrefix) || currentPath.startsWith(oldPrefix + "/")) {
                currentPath = newPrefix + currentPath.substring(oldPrefix.length());
            }
            loadFolderTree(currentRepo);
            loadContents(currentRepo, currentPath);
            scheduleBuildCheck(2500);
            return;
        }
        GitHubApi.ContentItem f = files.get(index);
        String newPath = newPrefix + f.path.substring(oldPrefix.length());
        tvHeader.setText("Переименование " + (index + 1) + "/" + files.size());
        api.renameFile(currentRepo, f.path, newPath, new GitHubApi.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                renameFolderFilesSequentially(files, index + 1, oldPrefix, newPrefix);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                updateUiState();
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void confirmDeleteFolder(String folderPath, String folderName) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить папку?")
                .setMessage("Будут удалены все файлы внутри «" + folderPath + "».")
                .setPositiveButton("Удалить всё", (d, w) -> {
                    setLoading(true);
                    api.getFolderFiles(currentRepo, folderPath, new GitHubApi.Callback<List<GitHubApi.ContentItem>>() {
                        @Override
                        public void onSuccess(List<GitHubApi.ContentItem> files) {
                            if (files.isEmpty()) {
                                setLoading(false);
                                Toast.makeText(MainActivity.this, "Файлы в папке не найдены", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            deleteFolderFilesSequentially(files, 0, folderPath);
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

    private void deleteFolderFilesSequentially(List<GitHubApi.ContentItem> files, int index, String folderPath) {
        if (index >= files.size()) {
            setLoading(false);
            Toast.makeText(this, "Папка удалена (" + files.size() + " файлов)", Toast.LENGTH_SHORT).show();
            if (currentPath.equals(folderPath) || currentPath.startsWith(folderPath + "/")) {
                int slash = folderPath.lastIndexOf('/');
                currentPath = slash > 0 ? folderPath.substring(0, slash) : "";
            }
            loadFolderTree(currentRepo);
            loadContents(currentRepo, currentPath);
            scheduleBuildCheck(2500);
            return;
        }
        GitHubApi.ContentItem f = files.get(index);
        tvHeader.setText("Удаление " + (index + 1) + "/" + files.size());
        api.deleteFile(currentRepo, f.path, f.sha, "Delete " + f.path, new GitHubApi.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                deleteFolderFilesSequentially(files, index + 1, folderPath);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                updateUiState();
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    // --- Работа с ZIP-архивами и обычной загрузкой ---
    private void handlePickedUris(List<Uri> uris, boolean fromShare) {
        if (uris.size() == 1) {
            Uri single = uris.get(0);
            String name = getFileName(single);
            if (name.toLowerCase().endsWith(".zip")) {
                showZipOptionsDialog(single, name, fromShare);
                return;
            }
        }
        uploadUriListSequentially(uris, 0, fromShare);
    }

    private void showZipOptionsDialog(Uri zipUri, String zipName, boolean fromShare) {
        String[] options = {
                "📂 Распаковать все файлы сюда",
                "☑️ Выбрать нужные файлы из архива",
                "📦 Загрузить как есть (" + zipName + ")"
        };
        new AlertDialog.Builder(this)
                .setTitle("Архив: " + zipName)
                .setItems(options, (d, which) -> {
                    if (which == 2) {
                        List<Uri> one = new ArrayList<>();
                        one.add(zipUri);
                        uploadUriListSequentially(one, 0, fromShare);
                    } else {
                        List<ZipFileItem> items = readZipEntries(zipUri);
                        if (items.isEmpty()) {
                            Toast.makeText(this, "Архив пуст или повреждён", Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (which == 0) {
                            uploadZipItemsSequentially(items, 0, fromShare);
                        } else {
                            showZipFileSelectorDialog(items, fromShare);
                        }
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showZipFileSelectorDialog(List<ZipFileItem> allItems, boolean fromShare) {
        String[] labels = new String[allItems.size()];
        boolean[] checked = new boolean[allItems.size()];
        for (int i = 0; i < allItems.size(); i++) {
            labels[i] = allItems.get(i).relativePath;
            checked[i] = false;
        }

        new AlertDialog.Builder(this)
                .setTitle("Выбери файлы (" + allItems.size() + ")")
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Загрузить выбранные", (d, w) -> {
                    List<ZipFileItem> selected = new ArrayList<>();
                    for (int i = 0; i < allItems.size(); i++) {
                        if (checked[i]) selected.add(allItems.get(i));
                    }
                    if (selected.isEmpty()) {
                        Toast.makeText(this, "Файлы не выбраны", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    uploadZipItemsSequentially(selected, 0, fromShare);
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private List<ZipFileItem> readZipEntries(Uri zipUri) {
        List<ZipFileItem> result = new ArrayList<>();
        byte[] zipBytes = readUriBytes(zipUri);
        if (zipBytes == null) return result;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName().replace("\\", "/").replaceAll("^/+", "");
                if (!entry.isDirectory()
                        && !name.isEmpty()
                        && !name.startsWith("__MACOSX/")
                        && !name.endsWith(".DS_Store")) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = zis.read(buf)) != -1) out.write(buf, 0, len);
                    result.add(new ZipFileItem(name, out.toByteArray()));
                }
                zis.closeEntry();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return result;
    }

    private void uploadZipItemsSequentially(List<ZipFileItem> items, int index, boolean fromShare) {
        if (index >= items.size()) {
            if (fromShare) clearSharedData();
            Toast.makeText(this, "Загружено из архива: " + items.size(), Toast.LENGTH_SHORT).show();
            loadContents(currentRepo, currentPath);
            loadFolderTree(currentRepo);
            scheduleBuildCheck(2500);
            return;
        }
        ZipFileItem item = items.get(index);
        String targetPath = currentPath.isEmpty() ? item.relativePath : currentPath + "/" + item.relativePath;
        setLoading(true);
        tvHeader.setText("Архив " + (index + 1) + "/" + items.size() + ": " + item.relativePath);

        api.uploadFile(currentRepo, targetPath, item.bytes, null, "Upload " + item.relativePath, new GitHubApi.Callback<String>() {
            @Override
            public void onSuccess(String result) {
                setLoading(false);
                uploadZipItemsSequentially(items, index + 1, fromShare);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                updateUiState();
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showCreateMenuDialog() {
        String[] options = {
                "📋 Файл из буфера обмена",
                "📄 Новый пустой файл",
                "📁 Новая папка"
        };
        new AlertDialog.Builder(this)
                .setTitle("Создать в " + (currentPath.isEmpty() ? "корне" : currentPath))
                .setItems(options, (d, which) -> {
                    if (which == 0) showNewFileFromClipboardDialog();
                    else if (which == 1) showCreateEmptyFileDialog();
                    else if (which == 2) showCreateFolderDialog();
                })
                .show();
    }

    private void showCreateEmptyFileDialog() {
        EditText etName = new EditText(this);
        etName.setHint("Например: Utils.java");
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        etName.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle("Новый пустой файл")
                .setView(etName)
                .setPositiveButton("Создать", (d, w) -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) return;
                    String targetPath = currentPath.isEmpty() ? name : currentPath + "/" + name;
                    setLoading(true);
                    api.uploadFile(currentRepo, targetPath, "".getBytes(StandardCharsets.UTF_8),
                            null, "Create " + name, new GitHubApi.Callback<String>() {
                                @Override
                                public void onSuccess(String result) {
                                    setLoading(false);
                                    Toast.makeText(MainActivity.this, "Создан: " + name, Toast.LENGTH_SHORT).show();
                                    loadContents(currentRepo, currentPath);
                                    loadFolderTree(currentRepo);
                                    Intent i = new Intent(MainActivity.this, EditorActivity.class);
                                    i.putExtra("repo", currentRepo);
                                    i.putExtra("path", targetPath);
                                    startActivity(i);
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

    private void showCreateFolderDialog() {
        EditText etName = new EditText(this);
        etName.setHint("Например: drawable или res/xml");
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        etName.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle("Новая папка")
                .setMessage("GitHub хранит папки через служебный файл .gitkeep")
                .setView(etName)
                .setPositiveButton("Создать", (d, w) -> {
                    String folder = etName.getText().toString().trim().replaceAll("^/+|/+$", "");
                    if (folder.isEmpty()) return;
                    String folderPath = currentPath.isEmpty() ? folder : currentPath + "/" + folder;
                    String gitkeepPath = folderPath + "/.gitkeep";
                    setLoading(true);
                    api.uploadFile(currentRepo, gitkeepPath, "".getBytes(StandardCharsets.UTF_8),
                            null, "Create folder " + folder, new GitHubApi.Callback<String>() {
                                @Override
                                public void onSuccess(String result) {
                                    setLoading(false);
                                    Toast.makeText(MainActivity.this, "Папка создана: " + folder, Toast.LENGTH_SHORT).show();
                                    loadFolderTree(currentRepo);
                                    loadContents(currentRepo, folderPath);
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
            handlePickedUris(new ArrayList<>(sharedUris), true);
        } else if (sharedText != null) {
            showSaveTextDialog(sharedText);
        }
    }

    private void uploadUriListSequentially(List<Uri> list, int index, boolean fromShare) {
        if (index >= list.size()) {
            if (fromShare) clearSharedData();
            Toast.makeText(this, "Загружено файлов: " + list.size(), Toast.LENGTH_SHORT).show();
            loadContents(currentRepo, currentPath);
            scheduleBuildCheck(2500);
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
        tvHeader.setText("Загрузка " + (index + 1) + "/" + list.size() + ": " + name);
        api.uploadFile(currentRepo, targetPath, bytes, null, "Upload " + name, new GitHubApi.Callback<String>() {
            @Override
            public void onSuccess(String result) {
                setLoading(false);
                uploadUriListSequentially(list, index + 1, fromShare);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                updateUiState();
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
                                    loadFolderTree(currentRepo);
                                    scheduleBuildCheck(2500);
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
        if (currentRepo == null) {
            loadRepos();
        } else {
            loadContents(currentRepo, currentPath);
            loadFolderTree(currentRepo);
            checkBuildStatus();
        }
    }

    private void loadRepos() {
        buildHandler.removeCallbacks(buildPollRunnable);
        currentRepo = null;
        currentPath = "";
        prefs.saveLastRepo("");
        treeFolders.clear();
        treeAdapter.notifyDataSetChanged();
        etSearchRepo.setText("");
        updateUiState();
        setLoading(true);
        api.getRepos(new GitHubApi.Callback<List<GitHubApi.RepoItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.RepoItem> result) {
                setLoading(false);
                allRepos.clear();
                allRepos.addAll(result);
                renderRepoList(etSearchRepo.getText().toString());
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void renderRepoList(String rawQuery) {
        String query = rawQuery == null ? "" : rawQuery.trim().toLowerCase();
        boolean filterActive = query.length() >= 2;
        Set<String> pinnedSet = prefs.getPinnedRepos();

        List<RowData> pinnedRows = new ArrayList<>();
        List<RowData> normalRows = new ArrayList<>();

        for (GitHubApi.RepoItem r : allRepos) {
            if (filterActive && !r.fullName.toLowerCase().contains(query)) continue;
            boolean isPin = pinnedSet.contains(r.fullName);
            String badge = isPin ? "PIN" : (r.isPrivate ? "PRIV" : "REPO");
            int color = isPin ? Color.parseColor("#D97706")
                    : (r.isPrivate ? Color.parseColor("#6366F1") : Color.parseColor("#2563EB"));
            String sub = (isPin ? "Закреплён • " : "") + "ветка: " + r.defaultBranch;
            RowData row = new RowData(badge, color, r.fullName, sub, "repo", r.fullName, "", isPin);
            if (isPin) pinnedRows.add(row);
            else normalRows.add(row);
        }

        rows.clear();
        rows.addAll(pinnedRows);
        rows.addAll(normalRows);
        adapter.notifyDataSetChanged();
    }

    private void loadContents(String repo, String path) {
        currentRepo = repo;
        currentPath = path;
        prefs.saveLastRepo(repo);
        if (repo.toLowerCase().endsWith("/gitquick") && prefs.getSelfRepo().isEmpty()) {
            prefs.saveSelfRepo(repo);
        }
        updateUiState();
        treeAdapter.notifyDataSetChanged();
        setLoading(true);
        api.getContents(repo, path, new GitHubApi.Callback<List<GitHubApi.ContentItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.ContentItem> result) {
                setLoading(false);
                rows.clear();
                for (GitHubApi.ContentItem c : result) {
                    boolean isDir = "dir".equals(c.type);
                    String sub = isDir ? "папка" : formatSize(c.size);
                    String badge = isDir ? "DIR" : getFileBadge(c.name);
                    int color = isDir ? Color.parseColor("#475569") : getFileBadgeColor(c.name);
                    rows.add(new RowData(badge, color, c.name, sub, c.type, c.path, c.sha, false));
                }
                adapter.notifyDataSetChanged();
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                if (path.isEmpty()) loadRepos();
            }
        });
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " Б";
        if (bytes < 1024 * 1024) return String.format("%.1f КБ", bytes / 1024.0);
        return String.format("%.2f МБ", bytes / (1024.0 * 1024.0));
    }

    private String getFileBadge(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "FILE";
        String ext = name.substring(dot + 1).toUpperCase();
        return ext.length() > 4 ? ext.substring(0, 4) : ext;
    }

    private int getFileBadgeColor(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".java") || lower.endsWith(".kt")) return Color.parseColor("#EA580C");
        if (lower.endsWith(".xml") || lower.endsWith(".html")) return Color.parseColor("#E11D48");
        if (lower.endsWith(".js") || lower.endsWith(".json")) return Color.parseColor("#CA8A04");
        if (lower.endsWith(".gradle") || lower.endsWith(".yml") || lower.endsWith(".yaml")) return Color.parseColor("#0D9488");
        if (lower.endsWith(".bin") || lower.endsWith(".apk") || lower.endsWith(".zip")) return Color.parseColor("#2563EB");
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".webp")) return Color.parseColor("#7C3AED");
        return Color.parseColor("#4B5563");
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
        etSearchRepo.setVisibility(inRepo ? View.GONE : View.VISIBLE);
        btnMenu.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        layoutBuildStatus.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        btnBack.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        btnPickFile.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        btnCreate.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        drawerLayout.setDrawerLockMode(inRepo ? DrawerLayout.LOCK_MODE_UNLOCKED : DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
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
            h.tvIcon.setText(item.badge);
            if (h.tvIcon.getBackground() != null) {
                GradientDrawable bg = (GradientDrawable) h.tvIcon.getBackground().mutate();
                bg.setColor(item.badgeColor);
            }
            h.tvTitle.setText(item.title);
            h.tvSubtitle.setText(item.subtitle);
            h.tvSubtitle.setVisibility(View.VISIBLE);

            h.itemView.setOnClickListener(v -> {
                if ("repo".equals(item.type)) {
                    openRepository(item.path);
                } else if ("dir".equals(item.type)) {
                    loadContents(currentRepo, item.path);
                } else {
                    Intent i = new Intent(MainActivity.this, EditorActivity.class);
                    i.putExtra("repo", currentRepo);
                    i.putExtra("path", item.path);
                    startActivity(i);
                }
            });

            h.itemView.setOnLongClickListener(v -> {
                if ("repo".equals(item.type)) {
                    String actionTitle = item.pinned ? "Открепить репозиторий" : "Закрепить наверху";
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle(item.title)
                            .setItems(new String[]{actionTitle}, (d, which) -> {
                                boolean nowPinned = prefs.togglePinRepo(item.path);
                                Toast.makeText(MainActivity.this,
                                        nowPinned ? "Закреплено наверху" : "Откреплено",
                                        Toast.LENGTH_SHORT).show();
                                renderRepoList(etSearchRepo.getText().toString());
                            })
                            .show();
                } else if ("dir".equals(item.type)) {
                    showFolderActionsDialog(item.path);
                } else {
                    showFileActionsDialog(item);
                }
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }

    // Обновлённое дерево папок в стиле новых тем
    class TreeAdapter extends RecyclerView.Adapter<TreeAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            LinearLayout row;
            TextView tvBadge, tvName;
            VH(LinearLayout row, TextView tvBadge, TextView tvName) {
                super(row);
                this.row = row;
                this.tvBadge = tvBadge;
                this.tvName = tvName;
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            float d = getResources().getDisplayMetrics().density;
            LinearLayout row = new LinearLayout(parent.getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lp.setMargins((int) (8 * d), (int) (2 * d), (int) (8 * d), (int) (2 * d));
            row.setLayoutParams(lp);

            TextView badge = new TextView(parent.getContext());
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams((int) (34 * d), (int) (22 * d));
            blp.setMarginEnd((int) (8 * d));
            badge.setLayoutParams(blp);
            badge.setGravity(Gravity.CENTER);
            badge.setTextSize(9f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setTextColor(Color.WHITE);

            TextView name = new TextView(parent.getContext());
            name.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            name.setTextSize(13f);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTextColor(getColor(R.color.text_primary));

            row.addView(badge);
            row.addView(name);
            return new VH(row, badge, name);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            String folderPath = treeFolders.get(pos);
            float d = getResources().getDisplayMetrics().density;
            boolean isRoot = folderPath.isEmpty();
            boolean isSelected = folderPath.equals(currentPath);

            int depth = isRoot ? 0 : folderPath.split("/").length;
            int leftPad = (int) ((8 + depth * 12) * d);
            h.row.setPadding(leftPad, (int) (7 * d), (int) (10 * d), (int) (7 * d));

            GradientDrawable rowBg = new GradientDrawable();
            rowBg.setCornerRadius(10 * d);
            rowBg.setColor(isSelected ? getColor(R.color.pill_build_bg) : Color.TRANSPARENT);
            if (isSelected) {
                rowBg.setStroke((int) (1 * d), getColor(R.color.bg_card_stroke));
            }
            h.row.setBackground(rowBg);

            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setCornerRadius(6 * d);
            badgeBg.setColor(isRoot ? Color.parseColor("#2563EB")
                    : (isSelected ? Color.parseColor("#0D9488") : Color.parseColor("#475569")));
            h.tvBadge.setBackground(badgeBg);
            h.tvBadge.setText(isRoot ? "ROOT" : "DIR");

            String shortName = isRoot ? "/ (корень)"
                    : (folderPath.contains("/") ? folderPath.substring(folderPath.lastIndexOf('/') + 1) : folderPath);
            h.tvName.setText(shortName);
            h.tvName.setTypeface(null, isSelected ? Typeface.BOLD : Typeface.NORMAL);

            h.row.setOnClickListener(v -> {
                drawerLayout.closeDrawer(GravityCompat.START);
                loadContents(currentRepo, folderPath);
            });

            if (!isRoot) {
                h.row.setOnLongClickListener(v -> {
                    drawerLayout.closeDrawer(GravityCompat.START);
                    showFolderActionsDialog(folderPath);
                    return true;
                });
            } else {
                h.row.setOnLongClickListener(null);
            }
        }

        @Override
        public int getItemCount() {
            return treeFolders.size();
        }
    }
}
