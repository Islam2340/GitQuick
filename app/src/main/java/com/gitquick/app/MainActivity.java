package com.gitquick.app;

import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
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
        String badge, title, subtitle, type, path;
        int badgeColor;
        boolean pinned;

        RowData(String badge, int badgeColor, String title, String subtitle, String type, String path, boolean pinned) {
            this.badge = badge;
            this.badgeColor = badgeColor;
            this.title = title;
            this.subtitle = subtitle;
            this.type = type;
            this.path = path;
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
                for (GitHubApi.RepoItem r
