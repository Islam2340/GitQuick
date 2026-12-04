package com.gitquick.app;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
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
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends AppCompatActivity {

    private static final String BUILD_CHANNEL_ID = "gitquick_build_channel_v3";
    private static final int REQ_POST_NOTIFICATIONS = 1042;

    private PrefsManager prefs;
    private GitHubApi api;

    private DrawerLayout drawerLayout;
    private TextView tvHeader, tvShareInfo, tvTreeTitle, tvBuildStatus;
    private EditText etSearchRepo;
    private Button btnMenu, btnNotify, btnTheme, btnDownloadZip, btnSelfUpdate, btnRefresh, btnToken, btnBack, btnPickFile, btnCreate, btnAllRepos;
    private Button btnUploadShared, btnCancelShare;
    private LinearLayout shareBanner, layoutBuildStatus;
    private ProgressBar progressBar, pbBuild;
    private RecyclerView recyclerView, recyclerTree;

    private LinearLayoutManager listLayoutManager;
    private LinearLayoutManager treeLayoutManager;

    private String currentRepo = null;
    private String currentPath = "";

    private boolean notifyOnBuildDone = false;
    private long lastNotifiedRunId = -1L;
    private long watchedRunId = -1L;
    private int nextNotificationId = 200;

    private final List<GitHubApi.RepoItem> allRepos = new ArrayList<>();
    private final List<RowData> rows = new ArrayList<>();
    private SimpleAdapter adapter;

    private final List<String> allRepoFolders = new ArrayList<>();
    private final List<String> visibleTreeFolders = new ArrayList<>();
    private final Set<String> collapsedFolders = new HashSet<>();
    private TreeAdapter treeAdapter;

    private final Map<String, Parcelable> scrollStates = new HashMap<>();

    private boolean selectionMode = false;
    private final Set<String> selectedPaths = new LinkedHashSet<>();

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

    private final ActivityResultLauncher<Uri> folderTreePicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), treeUri -> {
                if (treeUri != null && currentRepo != null) {
                    showMultiFolderSelectionDialog(treeUri);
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

    static class PickableFolder {
        String docId;
        String displayName;
        String uploadPrefix;
        boolean isCurrentRoot;

        PickableFolder(String docId, String displayName, String uploadPrefix, boolean isCurrentRoot) {
            this.docId = docId;
            this.displayName = displayName;
            this.uploadPrefix = uploadPrefix;
            this.isCurrentRoot = isCurrentRoot;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new PrefsManager(this);
        applySavedTheme();

        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        createNotificationChannel();

        drawerLayout = findViewById(R.id.drawerLayout);
        tvHeader = findViewById(R.id.tvHeader);
        tvShareInfo = findViewById(R.id.tvShareInfo);
        tvTreeTitle = findViewById(R.id.tvTreeTitle);
        tvBuildStatus = findViewById(R.id.tvBuildStatus);
        etSearchRepo = findViewById(R.id.etSearchRepo);
        btnMenu = findViewById(R.id.btnMenu);
        btnNotify = findViewById(R.id.btnNotify);
        btnTheme = findViewById(R.id.btnTheme);
        btnDownloadZip = findViewById(R.id.btnDownloadZip);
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

        notifyOnBuildDone = prefs.isNotifyBuildDone();
        applyToolbarButtonIcons();

        listLayoutManager = new LinearLayoutManager(this);
        adapter = new SimpleAdapter();
        recyclerView.setLayoutManager(listLayoutManager);
        recyclerView.setAdapter(adapter);

        treeLayoutManager = new LinearLayoutManager(this);
        treeAdapter = new TreeAdapter();
        recyclerTree.setLayoutManager(treeLayoutManager);
        recyclerTree.setAdapter(treeAdapter);

        btnMenu.setOnClickListener(v -> drawerLayout.openDrawer(GravityCompat.START));
        btnAllRepos.setOnClickListener(v -> {
            drawerLayout.closeDrawer(GravityCompat.START);
            exitSelectionMode();
            loadRepos();
        });
        btnNotify.setOnClickListener(v -> toggleBuildNotification());
        btnTheme.setOnClickListener(v -> toggleTheme());
        if (btnDownloadZip != null) {
            btnDownloadZip.setOnClickListener(v -> downloadRepoZipByName(currentRepo));
        }
        btnToken.setOnClickListener(v -> showTokenDialog());
        btnRefresh.setOnClickListener(v -> reloadCurrent());
        btnSelfUpdate.setOnClickListener(v -> startSelfUpdateFlow());

        btnBack.setOnClickListener(v -> {
            if (selectionMode) {
                exitSelectionMode();
            } else {
                goBackOneLevel();
            }
        });

        btnPickFile.setOnClickListener(v -> {
            if (selectionMode) {
                showBatchMoveDialog();
            } else {
                multiFilePicker.launch(new String[]{"*/*"});
            }
        });

        btnCreate.setOnClickListener(v -> {
            if (selectionMode) {
                confirmBatchDelete();
            } else {
                showCreateMenuDialog();
            }
        });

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
                } else if (selectionMode) {
                    exitSelectionMode();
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
            if (notifyOnBuildDone) {
                scheduleBuildCheck(1000);
            }
        }
    }

    private void applyToolbarButtonIcons() {
        applyDrawableIfExists(btnTheme, "ic_btn_theme");
        applyDrawableIfExists(btnDownloadZip, "ic_btn_zip");
        applyDrawableIfExists(btnSelfUpdate, "ic_btn_upload");
        applyDrawableIfExists(btnRefresh, "ic_btn_refresh");
        applyDrawableIfExists(btnToken, "ic_btn_token");
        applyApkBadgeIcon("Actions");
        updateNotifyButtonIcon();
    }

    private void applyDrawableIfExists(Button btn, String drawableName) {
        if (btn == null) return;
        int resId = getResources().getIdentifier(drawableName, "drawable", getPackageName());
        if (resId != 0) {
            btn.setText("");
            btn.setBackgroundResource(resId);
        }
    }

    private void applyApkBadgeIcon(String label) {
        if (tvBuildStatus == null) return;
        tvBuildStatus.setText(label);
        int resId = getResources().getIdentifier("ic_btn_apk", "drawable", getPackageName());
        if (resId != 0) {
            Drawable d = ContextCompat.getDrawable(this, resId);
            if (d != null) {
                int sizePx = (int) (18 * getResources().getDisplayMetrics().density);
                d.setBounds(0, 0, sizePx, sizePx);
                tvBuildStatus.setCompoundDrawables(d, null, null, null);
                tvBuildStatus.setCompoundDrawablePadding((int) (4 * getResources().getDisplayMetrics().density));
            }
        }
    }

    private void downloadRepoZipByName(String repoFullName) {
        if (api == null || repoFullName == null || repoFullName.isEmpty()) return;
        String repoShort = repoFullName.contains("/")
                ? repoFullName.substring(repoFullName.lastIndexOf('/') + 1)
                : repoFullName;
        final String fileName = repoShort + ".zip";
        final File tempZip = new File(getCacheDir(), "repo_export.zip");

        setLoading(true);
        Toast.makeText(this, "Скачивание " + fileName + "...", Toast.LENGTH_SHORT).show();

        api.downloadRepoZip(repoFullName, tempZip, new GitHubApi.Callback<File>() {
            @Override
            public void onSuccess(File file) {
                setLoading(false);
                boolean saved = saveFileToDownloads(file, fileName);
                hapticLight(recyclerView);
                if (saved) {
                    Toast.makeText(MainActivity.this, "Сохранено в Загрузки: " + fileName, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(MainActivity.this, "Не удалось сохранить в Загрузки", Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private boolean saveFileToDownloads(File srcFile, String fileName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                values.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);

                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return false;

                try (InputStream in = new FileInputStream(srcFile);
                     OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) return false;
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
                }
                return true;
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists() && !dir.mkdirs()) return false;
                File outFile = new File(dir, fileName);
                try (InputStream in = new FileInputStream(srcFile);
                     FileOutputStream out = new FileOutputStream(outFile)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
                }
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }

    // --- Выбор одной или нескольких папок для загрузки с сохранением структуры ---
    private void showMultiFolderSelectionDialog(Uri treeUri) {
        setLoading(true);
        tvHeader.setText("Чтение папок...");

        new Thread(() -> {
            String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId);
            String rootName = queryDocumentName(rootDocUri);
            if (rootName == null || rootName.isEmpty()) rootName = "Папка";

            List<PickableFolder> candidates = new ArrayList<>();
            candidates.add(new PickableFolder(
                    rootDocId,
                    "📁 " + rootName + " (вся выбранная папка)",
                    rootName,
                    true
            ));

            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId);
            String[] projection = {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
            };

            List<PickableFolder> subFolders = new ArrayList<>();
            try (Cursor c = getContentResolver().query(childrenUri, projection, null, null, null)) {
                if (c != null) {
                    int idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
                    int nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                    int mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);

                    while (c.moveToNext()) {
                        if (idCol < 0 || nameCol < 0) continue;
                        String docId = c.getString(idCol);
                        String name = c.getString(nameCol);
                        String mime = mimeCol >= 0 ? c.getString(mimeCol) : "";
                        if (name == null || name.isEmpty() || "__MACOSX".equals(name) || name.startsWith(".")) {
                            continue;
                        }
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                            subFolders.add(new PickableFolder(docId, "   📂 " + name, name, false));
                        }
                    }
                }
            } catch (Exception ignored) {}

            Collections.sort(subFolders, (a, b) -> a.uploadPrefix.compareToIgnoreCase(b.uploadPrefix));
            candidates.addAll(subFolders);

            runOnUiThread(() -> {
                setLoading(false);
                updateUiState();

                if (subFolders.isEmpty()) {
                    // Внутри нет подпапок — сразу загружаем выбранную папку целиком
                    importSelectedFolders(treeUri, Collections.singletonList(candidates.get(0)));
                    return;
                }

                String[] labels = new String[candidates.size()];
                boolean[] checked = new boolean[candidates.size()];
                for (int i = 0; i < candidates.size(); i++) {
                    labels[i] = candidates.get(i).displayName;
                    checked[i] = false;
                }

                AlertDialog dialog = new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Отметь папки для загрузки")
                        .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> {
                            checked[which] = isChecked;
                            if (which == 0 && isChecked) {
                                // Если выбрана вся корневая папка — снимаем дубли с подпапок
                                for (int k = 1; k < checked.length; k++) {
                                    checked[k] = false;
                                    ((AlertDialog) d).getListView().setItemChecked(k, false);
                                }
                            } else if (which > 0 && isChecked && checked[0]) {
                                checked[0] = false;
                                ((AlertDialog) d).getListView().setItemChecked(0, false);
                            }
                        })
                        .setPositiveButton("Загрузить выбранные", (d, w) -> {
                            List<PickableFolder> selected = new ArrayList<>();
                            for (int i = 0; i < candidates.size(); i++) {
                                if (checked[i]) selected.add(candidates.get(i));
                            }
                            if (selected.isEmpty()) {
                                Toast.makeText(MainActivity.this, "Ни одна папка не отмечена", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            importSelectedFolders(treeUri, selected);
                        })
                        .setNegativeButton("Отмена", null)
                        .create();
                dialog.show();
            });
        }).start();
    }

    private void importSelectedFolders(Uri treeUri, List<PickableFolder> selectedFolders) {
        setLoading(true);
        tvHeader.setText("Подготовка файлов...");

        new Thread(() -> {
            List<ZipFileItem> collected = new ArrayList<>();
            for (PickableFolder pf : selectedFolders) {
                collectFolderFilesRecursive(treeUri, pf.docId, pf.uploadPrefix, collected);
            }

            runOnUiThread(() -> {
                setLoading(false);
                updateUiState();
                if (collected.isEmpty()) {
                    Toast.makeText(MainActivity.this, "В отмеченных папках нет файлов", Toast.LENGTH_SHORT).show();
                    return;
                }
                uploadZipItemsSequentially(collected, 0, false);
            });
        }).start();
    }

    private void collectFolderFilesRecursive(Uri treeUri, String parentDocId, String relPrefix, List<ZipFileItem> out) {
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        String[] projection = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };

        try (Cursor c = getContentResolver().query(childrenUri, projection, null, null, null)) {
            if (c == null) return;
            int idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
            int nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
            int mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);

            while (c.moveToNext()) {
                if (idCol < 0 || nameCol < 0) continue;
                String docId = c.getString(idCol);
                String name = c.getString(nameCol);
                String mime = mimeCol >= 0 ? c.getString(mimeCol) : "";
                if (name == null || name.isEmpty() || "__MACOSX".equals(name) || ".DS_Store".equals(name)) {
                    continue;
                }

                String nextRel = relPrefix.isEmpty() ? name : (relPrefix + "/" + name);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    collectFolderFilesRecursive(treeUri, docId, nextRel, out);
                } else {
                    Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    byte[] bytes = readUriBytes(docUri);
                    if (bytes != null) {
                        out.add(new ZipFileItem(nextRel, bytes));
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private String queryDocumentName(Uri docUri) {
        try (Cursor c = getContentResolver().query(docUri,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return "";
    }

    private Uri getPleasantSoundUri() {
        int rawId = getResources().getIdentifier("build_done", "raw", getPackageName());
        if (rawId != 0) {
            return Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + getPackageName() + "/" + rawId);
        }
        return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    BUILD_CHANNEL_ID,
                    "Статус сборок GitQuick",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            channel.setDescription("Уведомление и мягкий звуковой сигнал о готовности APK");
            Uri soundUri = getPleasantSoundUri();
            if (soundUri != null) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                channel.setSound(soundUri, attrs);
            }
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    private void playPleasantChime() {
        try {
            int rawId = getResources().getIdentifier("build_done", "raw", getPackageName());
            if (rawId != 0) {
                MediaPlayer mp = MediaPlayer.create(this, rawId);
                if (mp != null) {
                    mp.setOnCompletionListener(MediaPlayer::release);
                    mp.start();
                    return;
                }
            }
            Uri fallback = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            if (fallback != null) {
                Ringtone r = RingtoneManager.getRingtone(getApplicationContext(), fallback);
                if (r != null) r.play();
            }
        } catch (Exception ignored) {}
    }

    private void updateNotifyButtonIcon() {
        if (btnNotify == null) return;
        int resId = getResources().getIdentifier("ic_btn_notify", "drawable", getPackageName());
        if (resId != 0) {
            btnNotify.setText("");
            btnNotify.setBackgroundResource(resId);
            btnNotify.setAlpha(notifyOnBuildDone ? 1.0f : 0.45f);
        } else {
            btnNotify.setText(notifyOnBuildDone ? "🔔" : "🔕");
        }
    }

    private void toggleBuildNotification() {
        if (!notifyOnBuildDone) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(
                            this,
                            new String[]{Manifest.permission.POST_NOTIFICATIONS},
                            REQ_POST_NOTIFICATIONS
                    );
                    return;
                }
            }
            notifyOnBuildDone = true;
            prefs.saveNotifyBuildDone(true);
            updateNotifyButtonIcon();
            playPleasantChime();
            Toast.makeText(this, "Уведомления о сборках включены для всех репозиториев", Toast.LENGTH_SHORT).show();
            scheduleBuildCheck(1000);
        } else {
            notifyOnBuildDone = false;
            watchedRunId = -1L;
            prefs.saveNotifyBuildDone(false);
            updateNotifyButtonIcon();
            Toast.makeText(this, "Уведомления о сборках выключены", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                notifyOnBuildDone = true;
                prefs.saveNotifyBuildDone(true);
                updateNotifyButtonIcon();
                playPleasantChime();
                Toast.makeText(this, "Уведомления о сборках включены для всех репозиториев", Toast.LENGTH_SHORT).show();
                scheduleBuildCheck(1000);
            } else {
                Toast.makeText(this, "Разрешение на уведомления не выдано", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void sendBuildFinishedNotification(String repoName, GitHubApi.WorkflowRun run) {
        boolean isSuccess = "success".equals(run.conclusion);
        playPleasantChime();

        String title = isSuccess
                ? "APK готов: " + repoName
                : "Ошибка сборки: " + repoName;
        String msg = (run.commitMsg == null || run.commitMsg.trim().isEmpty())
                ? run.name + " (#" + run.id + ")"
                : run.commitMsg.trim();

        Intent openIntent = new Intent(this, ActionsActivity.class);
        openIntent.putExtra("repo", repoName);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, (int) (run.id % 100000), openIntent, flags);

        Uri soundUri = getPleasantSoundUri();
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, BUILD_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(msg)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setSound(soundUri)
                .setAutoCancel(true)
                .setContentIntent(pi);

        try {
            NotificationManagerCompat.from(this).notify(nextNotificationId++, builder.build());
        } catch (SecurityException ignored) {}
    }

    private void hapticLight(View v) {
        if (v != null) {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        }
    }

    private String currentScrollKey() {
        return currentRepo == null ? "repos" : (currentRepo + ":" + currentPath);
    }

    private void saveScrollPosition() {
        if (listLayoutManager != null) {
            scrollStates.put(currentScrollKey(), listLayoutManager.onSaveInstanceState());
        }
    }

    private void restoreScrollPosition() {
        Parcelable state = scrollStates.get(currentScrollKey());
        if (state != null && listLayoutManager != null) {
            recyclerView.post(() -> listLayoutManager.onRestoreInstanceState(state));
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
        saveScrollPosition();
        int next = (prefs.getThemeMode() == 1) ? 2 : 1;
        prefs.saveThemeMode(next);
        AppCompatDelegate.setDefaultNightMode(
                next == 1 ? AppCompatDelegate.MODE_NIGHT_NO : AppCompatDelegate.MODE_NIGHT_YES
        );
    }

    @Override
    protected void onResume() {
        super.onResume();
        notifyOnBuildDone = prefs.isNotifyBuildDone();
        updateNotifyButtonIcon();
        restoreScrollPosition();
        if (api != null && (currentRepo != null || notifyOnBuildDone)) {
            scheduleBuildCheck(1500);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveScrollPosition();
        if (!notifyOnBuildDone) {
            buildHandler.removeCallbacks(buildPollRunnable);
        }
    }

    @Override
    protected void onDestroy() {
        buildHandler.removeCallbacks(buildPollRunnable);
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void openRepository(String repo) {
        saveScrollPosition();
        exitSelectionMode();
        currentRepo = repo;
        watchedRunId = -1L;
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
                allRepoFolders.clear();
                allRepoFolders.addAll(result);
                rebuildVisibleTree();
            }

            @Override
            public void onError(String error) {}
        });
    }

    private boolean hasChildFolder(String folderPath) {
        String prefix = folderPath + "/";
        for (String f : allRepoFolders) {
            if (f.startsWith(prefix)) return true;
        }
        return false;
    }

    private boolean isAncestorCollapsed(String folderPath) {
        for (String collapsed : collapsedFolders) {
            if (folderPath.startsWith(collapsed + "/")) {
                return true;
            }
        }
        return false;
    }

    private void toggleFolderCollapse(String folderPath) {
        if (collapsedFolders.contains(folderPath)) {
            collapsedFolders.remove(folderPath);
        } else {
            collapsedFolders.add(folderPath);
        }
        rebuildVisibleTree();
    }

    private void rebuildVisibleTree() {
        Parcelable treeState = treeLayoutManager != null ? treeLayoutManager.onSaveInstanceState() : null;
        visibleTreeFolders.clear();
        visibleTreeFolders.add("");
        for (String folder : allRepoFolders) {
            if (!isAncestorCollapsed(folder)) {
                visibleTreeFolders.add(folder);
            }
        }
        treeAdapter.notifyDataSetChanged();
        if (treeState != null && treeLayoutManager != null) {
            recyclerTree.post(() -> treeLayoutManager.onRestoreInstanceState(treeState));
        }
    }

    private void enterSelectionMode(RowData initialItem) {
        selectionMode = true;
        selectedPaths.clear();
        if (initialItem != null) {
            selectedPaths.add(initialItem.path);
        }
        updateUiState();
        adapter.notifyDataSetChanged();
    }

    private void exitSelectionMode() {
        if (!selectionMode && selectedPaths.isEmpty()) return;
        selectionMode = false;
        selectedPaths.clear();
        updateUiState();
        adapter.notifyDataSetChanged();
    }

    private void toggleSelectItem(RowData item) {
        if (selectedPaths.contains(item.path)) {
            selectedPaths.remove(item.path);
        } else {
            selectedPaths.add(item.path);
        }
        if (selectedPaths.isEmpty()) {
            exitSelectionMode();
        } else {
            updateUiState();
            adapter.notifyDataSetChanged();
        }
    }

    private RowData findRowByPath(String path) {
        for (RowData r : rows) {
            if (r.path.equals(path)) return r;
        }
        return null;
    }

    private void confirmBatchDelete() {
        List<RowData> targets = new ArrayList<>();
        for (String p : selectedPaths) {
            RowData r = findRowByPath(p);
            if (r != null) targets.add(r);
        }
        if (targets.isEmpty()) return;

        new AlertDialog.Builder(this)
                .setTitle("Удалить выбранное (" + targets.size() + ")?")
                .setMessage("Выбранные файлы и содержимое папок будут удалены из репозитория.")
                .setPositiveButton("Удалить", (d, w) -> {
                    exitSelectionMode();
                    processBatchDelete(targets, 0);
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void processBatchDelete(List<RowData> targets, int index) {
        if (index >= targets.size()) {
            setLoading(false);
            updateUiState();
            Toast.makeText(this, "Удалено элементов: " + targets.size(), Toast.LENGTH_SHORT).show();
            loadContents(currentRepo, currentPath);
            loadFolderTree(currentRepo);
            scheduleBuildCheck(2500);
            return;
        }
        RowData item = targets.get(index);
        setLoading(true);
        tvHeader.setText("Удаление " + (index + 1) + "/" + targets.size() + ": " + item.title);

        if ("dir".equals(item.type)) {
            api.getFolderFiles(currentRepo, item.path, new GitHubApi.Callback<List<GitHubApi.ContentItem>>() {
                @Override
                public void onSuccess(List<GitHubApi.ContentItem> files) {
                    deleteFolderFilesSequentially(files, 0, item.path, () -> processBatchDelete(targets, index + 1));
                }

                @Override
                public void onError(String error) {
                    setLoading(false);
                    updateUiState();
                    Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                }
            });
        } else {
            api.deleteFile(currentRepo, item.path, item.sha, "Delete " + item.title, new GitHubApi.Callback<Void>() {
                @Override
                public void onSuccess(Void result) {
                    processBatchDelete(targets, index + 1);
                }

                @Override
                public void onError(String error) {
                    setLoading(false);
                    updateUiState();
                    Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private void showBatchMoveDialog() {
        List<RowData> targets = new ArrayList<>();
        for (String p : selectedPaths) {
            RowData r = findRowByPath(p);
            if (r != null) targets.add(r);
        }
        if (targets.isEmpty()) return;

        List<String> destFolders = new ArrayList<>();
        destFolders.add("");
        destFolders.addAll(allRepoFolders);

        String[] labels = new String[destFolders.size()];
        for (int i = 0; i < destFolders.size(); i++) {
            String f = destFolders.get(i);
            labels[i] = f.isEmpty() ? "/ (корень)" : f;
        }

        new AlertDialog.Builder(this)
                .setTitle("Переместить (" + targets.size() + ") в папку:")
                .setItems(labels, (d, which) -> {
                    String destFolder = destFolders.get(which);
                    exitSelectionMode();
                    processBatchMove(targets, 0, destFolder);
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void processBatchMove(List<RowData> targets, int index, String destFolder) {
        if (index >= targets.size()) {
            setLoading(false);
            updateUiState();
            Toast.makeText(this, "Перемещено элементов: " + targets.size(), Toast.LENGTH_SHORT).show();
            loadContents(currentRepo, currentPath);
            loadFolderTree(currentRepo);
            scheduleBuildCheck(2500);
            return;
        }
        RowData item = targets.get(index);
        setLoading(true);
        tvHeader.setText("Перемещение " + (index + 1) + "/" + targets.size() + ": " + item.title);

        if ("dir".equals(item.type)) {
            String newFolderRoot = destFolder.isEmpty() ? item.title : destFolder + "/" + item.title;
            if (newFolderRoot.equals(item.path) || newFolderRoot.startsWith(item.path + "/")) {
                processBatchMove(targets, index + 1, destFolder);
                return;
            }
            api.getFolderFiles(currentRepo, item.path, new GitHubApi.Callback<List<GitHubApi.ContentItem>>() {
                @Override
                public void onSuccess(List<GitHubApi.ContentItem> files) {
                    renameFolderFilesSequentially(files, 0, item.path, newFolderRoot,
                            () -> processBatchMove(targets, index + 1, destFolder));
                }

                @Override
                public void onError(String error) {
                    setLoading(false);
                    updateUiState();
                    Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                }
            });
        } else {
            String newFilePath = destFolder.isEmpty() ? item.title : destFolder + "/" + item.title;
            if (newFilePath.equals(item.path)) {
                processBatchMove(targets, index + 1, destFolder);
                return;
            }
            api.renameFile(currentRepo, item.path, newFilePath, new GitHubApi.Callback<Void>() {
                @Override
                public void onSuccess(Void result) {
                    processBatchMove(targets, index + 1, destFolder);
                }

                @Override
                public void onError(String error) {
                    setLoading(false);
                    updateUiState();
                    Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private void scheduleBuildCheck(long delayMs) {
        buildHandler.removeCallbacks(buildPollRunnable);
        buildHandler.postDelayed(buildPollRunnable, delayMs);
    }

    private void checkBuildStatus() {
        if (api == null) return;
        final String targetRepo = currentRepo != null ? currentRepo : prefs.getLastRepo();
        if (targetRepo == null || targetRepo.isEmpty()) return;

        api.getWorkflowRuns(targetRepo, new GitHubApi.Callback<List<GitHubApi.WorkflowRun>>() {
            @Override
            public void onSuccess(List<GitHubApi.WorkflowRun> runs) {
                if (runs.isEmpty()) {
                    if (targetRepo.equals(currentRepo)) {
                        pbBuild.setVisibility(View.GONE);
                        applyApkBadgeIcon("Actions");
                    }
                    return;
                }
                GitHubApi.WorkflowRun latest = runs.get(0);
                if (!"completed".equals(latest.status)) {
                    watchedRunId = latest.id;
                    if (targetRepo.equals(currentRepo)) {
                        pbBuild.setVisibility(View.VISIBLE);
                        applyApkBadgeIcon("Build");
                    }
                    scheduleBuildCheck(5000);
                } else {
                    if (notifyOnBuildDone && latest.id != lastNotifiedRunId && (watchedRunId == latest.id || watchedRunId == -1L)) {
                        lastNotifiedRunId = latest.id;
                        sendBuildFinishedNotification(targetRepo, latest);
                    }
                    if (targetRepo.equals(currentRepo)) {
                        pbBuild.setVisibility(View.GONE);
                        if ("success".equals(latest.conclusion)) {
                            applyApkBadgeIcon("APK");
                        } else {
                            applyApkBadgeIcon("Ошибка");
                        }
                    }
                    if (notifyOnBuildDone) {
                        scheduleBuildCheck(10000);
                    }
                }
            }

            @Override
            public void onError(String error) {
                if (targetRepo.equals(currentRepo)) {
                    pbBuild.setVisibility(View.GONE);
                }
                if (notifyOnBuildDone) {
                    scheduleBuildCheck(6000);
                }
            }
        });
    }

    private void showFileActionsDialog(RowData item) {
        String[] options = {"☑️ Выбрать несколько", "✏️ Изменить", "📝 Переименовать", "🗑️ Удалить"};
        new AlertDialog.Builder(this)
                .setTitle(item.title)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        enterSelectionMode(item);
                    } else if (which == 1) {
                        saveScrollPosition();
                        Intent i = new Intent(MainActivity.this, EditorActivity.class);
                        i.putExtra("repo", currentRepo);
                        i.putExtra("path", item.path);
                        startActivity(i);
                    } else if (which == 2) {
                        showRenameFileDialog(item);
                    } else if (which == 3) {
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

    private void showFolderActionsDialog(RowData item, String folderPath) {
        if (folderPath == null || folderPath.isEmpty()) return;
        int idx = folderPath.lastIndexOf('/');
        String folderName = idx >= 0 ? folderPath.substring(idx + 1) : folderPath;

        String[] options = item != null
                ? new String[]{"☑️ Выбрать несколько", "📝 Переименовать папку", "🗑️ Удалить папку"}
                : new String[]{"📝 Переименовать папку", "🗑️ Удалить папку"};

        new AlertDialog.Builder(this)
                .setTitle("Папка: " + folderName)
                .setItems(options, (d, which) -> {
                    int actionIdx = item != null ? which - 1 : which;
                    if (actionIdx == -1) {
                        enterSelectionMode(item);
                    } else if (actionIdx == 0) {
                        showRenameFolderDialog(folderPath, folderName);
                    } else if (actionIdx == 1) {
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
                            renameFolderFilesSequentially(files, 0, oldFolderPath, newFolderPath, () -> {
                                setLoading(false);
                                Toast.makeText(MainActivity.this, "Папка переименована", Toast.LENGTH_SHORT).show();
                                if (currentPath.equals(oldFolderPath) || currentPath.startsWith(oldFolderPath + "/")) {
                                    currentPath = newFolderPath + currentPath.substring(oldFolderPath.length());
                                }
                                loadFolderTree(currentRepo);
                                loadContents(currentRepo, currentPath);
                                scheduleBuildCheck(2500);
                            });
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

    private void renameFolderFilesSequentially(List<GitHubApi.ContentItem> files, int index, String oldPrefix, String newPrefix, Runnable onDone) {
        if (index >= files.size()) {
            if (onDone != null) onDone.run();
            return;
        }
        GitHubApi.ContentItem f = files.get(index);
        String newPath = newPrefix + f.path.substring(oldPrefix.length());
        tvHeader.setText("Переименование " + (index + 1) + "/" + files.size());
        api.renameFile(currentRepo, f.path, newPath, new GitHubApi.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                renameFolderFilesSequentially(files, index + 1, oldPrefix, newPrefix, onDone);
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
                            deleteFolderFilesSequentially(files, 0, folderPath, () -> {
                                setLoading(false);
                                Toast.makeText(MainActivity.this, "Папка удалена (" + files.size() + " файлов)", Toast.LENGTH_SHORT).show();
                                if (currentPath.equals(folderPath) || currentPath.startsWith(folderPath + "/")) {
                                    int slash = folderPath.lastIndexOf('/');
                                    currentPath = slash > 0 ? folderPath.substring(0, slash) : "";
                                }
                                loadFolderTree(currentRepo);
                                loadContents(currentRepo, currentPath);
                                scheduleBuildCheck(2500);
                            });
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

    private void deleteFolderFilesSequentially(List<GitHubApi.ContentItem> files, int index, String folderPath, Runnable onDone) {
        if (index >= files.size()) {
            if (onDone != null) onDone.run();
            return;
        }
        GitHubApi.ContentItem f = files.get(index);
        tvHeader.setText("Удаление " + (index + 1) + "/" + files.size());
        api.deleteFile(currentRepo, f.path, f.sha, "Delete " + f.path, new GitHubApi.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                deleteFolderFilesSequentially(files, index + 1, folderPath, onDone);
            }

            @Override
            public void onError(String error) {
                setLoading(false);
                updateUiState();
                Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void handlePickedUris(List<Uri> uris, boolean fromShare) {
        hapticLight(btnPickFile);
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
            hapticLight(recyclerView);
            Toast.makeText(this, "Загружено файлов: " + items.size(), Toast.LENGTH_SHORT).show();
            loadContents(currentRepo, currentPath);
            loadFolderTree(currentRepo);
            scheduleBuildCheck(2500);
            return;
        }
        ZipFileItem item = items.get(index);
        String targetPath = currentPath.isEmpty() ? item.relativePath : currentPath + "/" + item.relativePath;
        setLoading(true);
        tvHeader.setText("Загрузка " + (index + 1) + "/" + items.size() + ": " + item.relativePath);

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
                "📁 Загрузить папку(и)",
                "📋 Файл из буфера обмена",
                "📄 Новый пустой файл",
                "📁 Новая папка"
        };
        new AlertDialog.Builder(this)
                .setTitle("Создать в " + (currentPath.isEmpty() ? "корне" : currentPath))
                .setItems(options, (d, which) -> {
                    if (which == 0) folderTreePicker.launch(null);
                    else if (which == 1) showNewFileFromClipboardDialog();
                    else if (which == 2) showCreateEmptyFileDialog();
                    else if (which == 3) showCreateFolderDialog();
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
                                    hapticLight(recyclerView);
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
                                    hapticLight(recyclerView);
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
            hapticLight(recyclerView);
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
                                    hapticLight(recyclerView);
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
        saveScrollPosition();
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
        if (!notifyOnBuildDone) {
            buildHandler.removeCallbacks(buildPollRunnable);
        }
        exitSelectionMode();
        currentRepo = null;
        currentPath = "";
        prefs.saveLastRepo("");
        allRepoFolders.clear();
        visibleTreeFolders.clear();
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
                restoreScrollPosition();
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
        saveScrollPosition();
        exitSelectionMode();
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
                restoreScrollPosition();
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
        saveScrollPosition();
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
        if (selectionMode) {
            tvHeader.setText("Выбрано: " + selectedPaths.size());
            btnBack.setText("✕ Отмена");
            btnPickFile.setText("Переместить");
            btnCreate.setText("Удалить");
        } else {
            tvHeader.setText(inRepo ? (currentPath.isEmpty() ? currentRepo : currentRepo + "/" + currentPath) : "Репозитории");
            btnBack.setText("← Назад");
            btnPickFile.setText("+ Файлы");
            btnCreate.setText("+ Создать");
        }
        etSearchRepo.setVisibility(inRepo ? View.GONE : View.VISIBLE);
        btnMenu.setVisibility(inRepo ? View.VISIBLE : View.GONE);
        if (btnNotify != null) btnNotify.setVisibility(View.VISIBLE);
        if (btnDownloadZip != null) btnDownloadZip.setVisibility(inRepo ? View.VISIBLE : View.GONE);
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
            boolean isChecked = selectionMode && selectedPaths.contains(item.path);

            h.tvIcon.setText(isChecked ? "✓" : item.badge);
            if (h.tvIcon.getBackground() != null) {
                GradientDrawable bg = (GradientDrawable) h.tvIcon.getBackground().mutate();
                bg.setColor(isChecked ? Color.parseColor("#16A34A") : item.badgeColor);
            }
            h.tvTitle.setText(item.title);
            h.tvSubtitle.setText(item.subtitle);
            h.tvSubtitle.setVisibility(View.VISIBLE);

            if (h.itemView.getBackground() != null) {
                GradientDrawable cardBg = (GradientDrawable) h.itemView.getBackground().mutate();
                float d = getResources().getDisplayMetrics().density;
                if (isChecked) {
                    cardBg.setColor(getColor(R.color.pill_build_bg));
                    cardBg.setStroke((int) (2 * d), Color.parseColor("#16A34A"));
                } else {
                    cardBg.setColor(getColor(R.color.bg_card));
                    cardBg.setStroke((int) (1 * d), getColor(R.color.bg_card_stroke));
                }
            }

            h.itemView.setOnClickListener(v -> {
                if (selectionMode) {
                    toggleSelectItem(item);
                    return;
                }
                if ("repo".equals(item.type)) {
                    openRepository(item.path);
                } else if ("dir".equals(item.type)) {
                    loadContents(currentRepo, item.path);
                } else {
                    saveScrollPosition();
                    Intent i = new Intent(MainActivity.this, EditorActivity.class);
                    i.putExtra("repo", currentRepo);
                    i.putExtra("path", item.path);
                    startActivity(i);
                }
            });

            h.itemView.setOnLongClickListener(v -> {
                hapticLight(v);
                if ("repo".equals(item.type)) {
                    String pinAction = item.pinned ? "Открепить репозиторий" : "Закрепить наверху";
                    String[] repoOptions = {pinAction, "Скачать ZIP"};
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle(item.title)
                            .setItems(repoOptions, (d, which) -> {
                                if (which == 0) {
                                    boolean nowPinned = prefs.togglePinRepo(item.path);
                                    Toast.makeText(MainActivity.this,
                                            nowPinned ? "Закреплено наверху" : "Откреплено",
                                            Toast.LENGTH_SHORT).show();
                                    renderRepoList(etSearchRepo.getText().toString());
                                } else if (which == 1) {
                                    downloadRepoZipByName(item.path);
                                }
                            })
                            .show();
                } else if (selectionMode) {
                    toggleSelectItem(item);
                } else if ("dir".equals(item.type)) {
                    showFolderActionsDialog(item, item.path);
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

    class TreeAdapter extends RecyclerView.Adapter<TreeAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            LinearLayout row;
            TextView tvToggle, tvBadge, tvName;
            VH(LinearLayout row, TextView tvToggle, TextView tvBadge, TextView tvName) {
                super(row);
                this.row = row;
                this.tvToggle = tvToggle;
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

            TextView toggle = new TextView(parent.getContext());
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams((int) (18 * d), ViewGroup.LayoutParams.WRAP_CONTENT);
            toggle.setLayoutParams(tlp);
            toggle.setGravity(Gravity.CENTER);
            toggle.setTextSize(10f);
            toggle.setTextColor(getColor(R.color.text_secondary));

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

            row.addView(toggle);
            row.addView(badge);
            row.addView(name);
            return new VH(row, toggle, badge, name);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            String folderPath = visibleTreeFolders.get(pos);
            float d = getResources().getDisplayMetrics().density;
            boolean isRoot = folderPath.isEmpty();
            boolean isSelected = folderPath.equals(currentPath);
            boolean canCollapse = !isRoot && hasChildFolder(folderPath);
            boolean isCollapsed = collapsedFolders.contains(folderPath);

            int depth = isRoot ? 0 : folderPath.split("/").length;
            int leftPad = (int) ((6 + depth * 12) * d);
            h.row.setPadding(leftPad, (int) (7 * d), (int) (10 * d), (int) (7 * d));

            h.tvToggle.setText(canCollapse ? (isCollapsed ? "▸" : "▾") : "");
            h.tvToggle.setOnClickListener(v -> {
                if (canCollapse) {
                    toggleFolderCollapse(folderPath);
                } else {
                    drawerLayout.closeDrawer(GravityCompat.START);
                    loadContents(currentRepo, folderPath);
                }
            });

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
                    hapticLight(v);
                    drawerLayout.closeDrawer(GravityCompat.START);
                    showFolderActionsDialog(null, folderPath);
                    return true;
                });
            } else {
                h.row.setOnLongClickListener(null);
            }
        }

        @Override
        public int getItemCount() {
            return visibleTreeFolders.size();
        }
    }
}
