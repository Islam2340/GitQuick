package com.gitquick.app;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class ActionsActivity extends AppCompatActivity {

    private static final long AUTO_REFRESH_INTERVAL_MS = 5000L;

    private GitHubApi api;
    private String repo;

    private TextView tvTitle, tvActiveBuildTitle, tvActiveBuildSub;
    private Button btnCancelRun, btnRunWorkflow, btnRefreshActions;
    private LinearLayout layoutActiveBuild;
    private View vPulseRing;
    private ProgressBar progressBar, pbRingSpinner, pbBuildActivity;
    private RecyclerView recyclerView;

    private final List<GitHubApi.WorkflowRun> runs = new ArrayList<>();
    private RunsAdapter adapter;

    private ObjectAnimator pulseAnimator;
    private final Handler pollHandler = new Handler(Looper.getMainLooper());
    private final Runnable pollRunnable = () -> loadRuns(true);

    private File pendingExportApkFile = null;
    private String pendingExportApkName = "app.apk";

    private final ActivityResultLauncher<String> saveApkToCustomFolderLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"), uri -> {
                if (uri != null && pendingExportApkFile != null && pendingExportApkFile.exists()) {
                    boolean ok = copyFileToUri(pendingExportApkFile, uri);
                    Toast.makeText(this, ok ? "APK сохранён в выбранную папку" : "Ошибка сохранения APK", Toast.LENGTH_LONG).show();
                }
                pendingExportApkFile = null;
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_actions);

        repo = getIntent().getStringExtra("repo");
        api = new GitHubApi(new PrefsManager(this).getToken());

        tvTitle = findViewById(R.id.tvTitle);
        tvActiveBuildTitle = findViewById(R.id.tvActiveBuildTitle);
        tvActiveBuildSub = findViewById(R.id.tvActiveBuildSub);
        btnCancelRun = findViewById(R.id.btnCancelRun);
        btnRunWorkflow = findViewById(R.id.btnRunWorkflow);
        btnRefreshActions = findViewById(R.id.btnRefreshActions);
        layoutActiveBuild = findViewById(R.id.layoutActiveBuild);
        vPulseRing = findViewById(R.id.vPulseRing);
        progressBar = findViewById(R.id.progressBar);
        pbRingSpinner = findViewById(R.id.pbRingSpinner);
        pbBuildActivity = findViewById(R.id.pbBuildActivity);
        recyclerView = findViewById(R.id.recyclerActions);

        tvTitle.setText("Actions: " + repo);

        adapter = new RunsAdapter();
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);

        btnCancelRun.setOnClickListener(v -> {
            GitHubApi.WorkflowRun active = findFirstActiveRun();
            if (active != null) {
                confirmCancelRun(active);
            }
        });
        btnRunWorkflow.setOnClickListener(v -> triggerLatestWorkflow());
        btnRefreshActions.setOnClickListener(v -> loadRuns(false));

        setupPulseAnimation();
        loadRuns(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (hasRunningWorkflows()) {
            startPulseAnimation();
            scheduleNextPoll();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopAutoPollAndAnimation();
    }

    @Override
    protected void onDestroy() {
        stopAutoPollAndAnimation();
        super.onDestroy();
    }

    private String formatSmartDateTime(String isoDate) {
        if (isoDate == null || isoDate.trim().isEmpty()) return "";
        try {
            SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            parser.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date date = parser.parse(isoDate);
            if (date == null) return "";

            Calendar itemCal = Calendar.getInstance();
            itemCal.setTime(date);

            Calendar nowCal = Calendar.getInstance();
            boolean isToday = itemCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR)
                    && itemCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR);

            SimpleDateFormat outFmt = new SimpleDateFormat(
                    isToday ? "HH:mm" : "dd.MM HH:mm",
                    Locale.getDefault()
            );
            return outFmt.format(date);
        } catch (Exception e) {
            return "";
        }
    }

    private GitHubApi.WorkflowRun findFirstActiveRun() {
        for (GitHubApi.WorkflowRun r : runs) {
            if (!"completed".equals(r.status)) {
                return r;
            }
        }
        return null;
    }

    private void confirmCancelRun(GitHubApi.WorkflowRun run) {
        String msg = run.commitMsg == null ? "" : run.commitMsg.trim();
        new AlertDialog.Builder(this)
                .setTitle("Отменить сборку #" + run.id + "?")
                .setMessage(msg.isEmpty() ? run.name : msg)
                .setPositiveButton("Отменить сборку", (d, w) -> {
                    progressBar.setVisibility(View.VISIBLE);
                    api.cancelWorkflowRun(repo, run.id, new GitHubApi.Callback<Void>() {
                        @Override
                        public void onSuccess(Void result) {
                            progressBar.setVisibility(View.GONE);
                            Toast.makeText(ActionsActivity.this, "Запрос на отмену отправлен", Toast.LENGTH_SHORT).show();
                            pollHandler.postDelayed(() -> loadRuns(true), 1500L);
                        }

                        @Override
                        public void onError(String error) {
                            progressBar.setVisibility(View.GONE);
                            Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .setNegativeButton("Нет", null)
                .show();
    }

    private void promptRevertToPreviousCommit(GitHubApi.WorkflowRun run) {
        String branch = (run.headBranch == null || run.headBranch.isEmpty()) ? "main" : run.headBranch;
        progressBar.setVisibility(View.VISIBLE);

        api.getPreviousCommit(repo, branch, new GitHubApi.PreviousCommitCallback() {
            @Override
            public void onFound(String parentSha, String parentMessage) {
                progressBar.setVisibility(View.GONE);
                String shortSha = parentSha.length() > 7 ? parentSha.substring(0, 7) : parentSha;
                String msg = (parentMessage == null || parentMessage.trim().isEmpty())
                        ? "(без сообщения)"
                        : parentMessage.trim();

                new AlertDialog.Builder(ActionsActivity.this)
                        .setTitle("Откатить на предыдущую версию?")
                        .setMessage("Ветка: " + branch
                                + "\nКоммит: " + shortSha + " — " + msg
                                + "\n\nВетка будет возвращена к этому коммиту.")
                        .setPositiveButton("Откатить", (d, w) -> {
                            progressBar.setVisibility(View.VISIBLE);
                            api.resetBranchToCommit(repo, branch, parentSha, new GitHubApi.Callback<Void>() {
                                @Override
                                public void onSuccess(Void result) {
                                    progressBar.setVisibility(View.GONE);
                                    Toast.makeText(ActionsActivity.this,
                                            "Ветка " + branch + " откачена на " + shortSha,
                                            Toast.LENGTH_SHORT).show();
                                    pollHandler.postDelayed(() -> loadRuns(true), 2000L);
                                }

                                @Override
                                public void onError(String error) {
                                    progressBar.setVisibility(View.GONE);
                                    Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                                }
                            });
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void triggerLatestWorkflow() {
        if (runs.isEmpty() || runs.get(0).workflowId == 0L) {
            Toast.makeText(this, "Сначала должен быть хотя бы один запуск workflow", Toast.LENGTH_SHORT).show();
            return;
        }
        GitHubApi.WorkflowRun latest = runs.get(0);
        String branch = (latest.headBranch == null || latest.headBranch.isEmpty()) ? "main" : latest.headBranch;

        new AlertDialog.Builder(this)
                .setTitle("Запустить сборку?")
                .setMessage("Workflow: " + latest.name + "\nВетка: " + branch)
                .setPositiveButton("Запустить", (d, w) -> {
                    progressBar.setVisibility(View.VISIBLE);
                    api.triggerWorkflowDispatch(repo, latest.workflowId, branch, new GitHubApi.Callback<Void>() {
                        @Override
                        public void onSuccess(Void result) {
                            progressBar.setVisibility(View.GONE);
                            Toast.makeText(ActionsActivity.this, "Сборка поставлена в очередь", Toast.LENGTH_SHORT).show();
                            pollHandler.postDelayed(() -> loadRuns(true), 2000L);
                        }

                        @Override
                        public void onError(String error) {
                            progressBar.setVisibility(View.GONE);
                            Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void setupPulseAnimation() {
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
                vPulseRing,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.92f, 1.12f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.92f, 1.12f),
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.45f, 0.95f)
        );
        pulseAnimator.setDuration(1100L);
        pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
    }

    private void startPulseAnimation() {
        if (pulseAnimator != null && !pulseAnimator.isStarted()) {
            pulseAnimator.start();
        }
    }

    private void stopPulseAnimation() {
        if (pulseAnimator != null && pulseAnimator.isRunning()) {
            pulseAnimator.cancel();
            vPulseRing.setScaleX(1f);
            vPulseRing.setScaleY(1f);
            vPulseRing.setAlpha(0.8f);
        }
    }

    private void scheduleNextPoll() {
        pollHandler.removeCallbacks(pollRunnable);
        pollHandler.postDelayed(pollRunnable, AUTO_REFRESH_INTERVAL_MS);
    }

    private void stopAutoPollAndAnimation() {
        pollHandler.removeCallbacks(pollRunnable);
        stopPulseAnimation();
    }

    private boolean hasRunningWorkflows() {
        return findFirstActiveRun() != null;
    }

    private void updateActiveBuildBanner() {
        GitHubApi.WorkflowRun activeRun = findFirstActiveRun();

        if (activeRun != null) {
            btnCancelRun.setVisibility(View.VISIBLE);
            layoutActiveBuild.setVisibility(View.VISIBLE);
            pbRingSpinner.setVisibility(View.VISIBLE);
            pbBuildActivity.setVisibility(View.VISIBLE);
            String msg = activeRun.commitMsg == null ? "" : activeRun.commitMsg.trim();
            tvActiveBuildTitle.setText("Сборка APK • авто 5с");
            tvActiveBuildSub.setText(msg.isEmpty() ? "Обновление каждые 5 сек" : msg + " • авто 5с");
            startPulseAnimation();
            scheduleNextPoll();
        } else {
            btnCancelRun.setVisibility(View.GONE);
            layoutActiveBuild.setVisibility(View.GONE);
            pbRingSpinner.setVisibility(View.GONE);
            pbBuildActivity.setVisibility(View.GONE);
            pollHandler.removeCallbacks(pollRunnable);
            stopPulseAnimation();
        }
    }

    private void loadRuns(boolean silent) {
        if (!silent) {
            progressBar.setVisibility(View.VISIBLE);
        }
        api.getWorkflowRuns(repo, new GitHubApi.Callback<List<GitHubApi.WorkflowRun>>() {
            @Override
            public void onSuccess(List<GitHubApi.WorkflowRun> result) {
                progressBar.setVisibility(View.GONE);
                runs.clear();
                runs.addAll(result);
                adapter.notifyDataSetChanged();
                updateActiveBuildBanner();
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                if (!silent) {
                    Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                } else if (hasRunningWorkflows()) {
                    scheduleNextPoll();
                }
            }
        });
    }

    private void onRunClicked(GitHubApi.WorkflowRun run) {
        if (!"completed".equals(run.status)) {
            confirmCancelRun(run);
            return;
        }
        if (!"success".equals(run.conclusion)) {
            showFailureLogDialog(run);
            return;
        }

        progressBar.setVisibility(View.VISIBLE);
        api.getArtifacts(repo, run.id, new GitHubApi.Callback<List<GitHubApi.ArtifactItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.ArtifactItem> artifacts) {
                progressBar.setVisibility(View.GONE);
                if (artifacts.isEmpty()) {
                    Toast.makeText(ActionsActivity.this, "Артефакты не найдены", Toast.LENGTH_SHORT).show();
                    return;
                }
                GitHubApi.ArtifactItem art = artifacts.get(0);
                File zipFile = new File(getCacheDir(), "artifact_" + run.id + ".zip");
                progressBar.setVisibility(View.VISIBLE);
                api.downloadArtifact(art.downloadUrl, zipFile, new GitHubApi.Callback<File>() {
                    @Override
                    public void onSuccess(File file) {
                        progressBar.setVisibility(View.GONE);
                        ApkInstaller.installFromZip(ActionsActivity.this, file);
                    }

                    @Override
                    public void onError(String error) {
                        progressBar.setVisibility(View.GONE);
                        Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                    }
                });
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void downloadApkAndSave(GitHubApi.WorkflowRun run, boolean toDownloads) {
        progressBar.setVisibility(View.VISIBLE);
        api.getArtifacts(repo, run.id, new GitHubApi.Callback<List<GitHubApi.ArtifactItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.ArtifactItem> artifacts) {
                if (artifacts.isEmpty()) {
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(ActionsActivity.this, "Артефакты не найдены", Toast.LENGTH_SHORT).show();
                    return;
                }
                GitHubApi.ArtifactItem art = artifacts.get(0);
                File zipFile = new File(getCacheDir(), "artifact_export_" + run.id + ".zip");
                api.downloadArtifact(art.downloadUrl, zipFile, new GitHubApi.Callback<File>() {
                    @Override
                    public void onSuccess(File file) {
                        progressBar.setVisibility(View.GONE);
                        File extractedApk = extractFirstApk(file, run.id);
                        if (extractedApk == null) {
                            Toast.makeText(ActionsActivity.this, "APK внутри архива не найден", Toast.LENGTH_LONG).show();
                            return;
                        }
                        String repoShort = (repo != null && repo.contains("/"))
                                ? repo.substring(repo.lastIndexOf('/') + 1)
                                : (repo != null ? repo : "app");
                        String outName = repoShort + "-" + run.id + ".apk";

                        if (toDownloads) {
                            boolean saved = saveApkToDownloads(extractedApk, outName);
                            Toast.makeText(ActionsActivity.this,
                                    saved ? "Сохранено в Downloads: " + outName : "Не удалось сохранить в Downloads",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            pendingExportApkFile = extractedApk;
                            pendingExportApkName = outName;
                            saveApkToCustomFolderLauncher.launch(outName);
                        }
                    }

                    @Override
                    public void onError(String error) {
                        progressBar.setVisibility(View.GONE);
                        Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                    }
                });
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private File extractFirstApk(File zipFile, long runId) {
        File outApk = new File(getCacheDir(), "exported_" + runId + ".apk");
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().toLowerCase().endsWith(".apk")) {
                    try (FileOutputStream fos = new FileOutputStream(outApk)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = zis.read(buf)) != -1) {
                            fos.write(buf, 0, len);
                        }
                    }
                    zis.closeEntry();
                    return outApk;
                }
                zis.closeEntry();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private boolean saveApkToDownloads(File apkFile, String fileName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                values.put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);

                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return false;
                return copyFileToUri(apkFile, uri);
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists() && !dir.mkdirs()) return false;
                File outFile = new File(dir, fileName);
                try (InputStream in = new FileInputStream(apkFile);
                     OutputStream out = new FileOutputStream(outFile)) {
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

    private boolean copyFileToUri(File srcFile, Uri destUri) {
        try (InputStream in = new FileInputStream(srcFile);
             OutputStream out = getContentResolver().openOutputStream(destUri)) {
            if (out == null) return false;
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void showFailureLogDialog(GitHubApi.WorkflowRun run) {
        progressBar.setVisibility(View.VISIBLE);
        api.getFailedJobLog(repo, run.id, new GitHubApi.Callback<String>() {
            @Override
            public void onSuccess(String logText) {
                progressBar.setVisibility(View.GONE);
                new AlertDialog.Builder(ActionsActivity.this)
                        .setTitle("Ошибка сборки #" + run.id)
                        .setMessage(logText)
                        .setPositiveButton("Копировать лог", (d, w) -> {
                            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("Build Log", logText));
                                Toast.makeText(ActionsActivity.this, "Лог скопирован", Toast.LENGTH_SHORT).show();
                            }
                        })
                        .setNegativeButton("Закрыть", null)
                        .show();
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, "Не удалось загрузить лог: " + error, Toast.LENGTH_LONG).show();
            }
        });
    }

    class RunsAdapter extends RecyclerView.Adapter<RunsAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            TextView tvIcon, tvTitle, tvSubtitle, tvTrailing;
            VH(View v) {
                super(v);
                tvIcon = v.findViewById(R.id.tvIcon);
                tvTitle = v.findViewById(R.id.tvTitle);
                tvSubtitle = v.findViewById(R.id.tvSubtitle);
                tvTrailing = v.findViewById(R.id.tvTrailing);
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
            GitHubApi.WorkflowRun r = runs.get(pos);
            String msg = r.commitMsg == null ? "" : r.commitMsg.trim();
            h.tvTitle.setText(msg.isEmpty() ? r.name : msg);
            h.tvSubtitle.setVisibility(View.VISIBLE);

            if (h.tvTrailing != null) {
                String timeText = formatSmartDateTime(r.createdAt);
                if (!timeText.isEmpty()) {
                    h.tvTrailing.setText(timeText);
                    h.tvTrailing.setVisibility(View.VISIBLE);
                } else {
                    h.tvTrailing.setVisibility(View.GONE);
                }
            }

            String badgeText;
            int badgeColor;

            if (!"completed".equals(r.status)) {
                badgeText = "RUN";
                badgeColor = Color.parseColor("#EA580C");
                h.tvSubtitle.setText(r.name + " • тап — отмена, зажать — откат");
            } else if ("success".equals(r.conclusion)) {
                badgeText = "OK";
                badgeColor = Color.parseColor("#16A34A");
                h.tvSubtitle.setText(r.name + " • тап — установить, зажать — опции");
            } else {
                badgeText = "ERR";
                badgeColor = Color.parseColor("#DC2626");
                h.tvSubtitle.setText(r.name + " • тап — ошибка, зажать — откат");
            }

            h.tvIcon.setText(badgeText);
            if (h.tvIcon.getBackground() != null) {
                GradientDrawable bg = (GradientDrawable) h.tvIcon.getBackground().mutate();
                bg.setColor(badgeColor);
            }

            h.itemView.setOnClickListener(v -> onRunClicked(r));
            h.itemView.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                if (!"completed".equals(r.status)) {
                    new AlertDialog.Builder(ActionsActivity.this)
                            .setTitle("Сборка #" + r.id)
                            .setItems(new String[]{"Откатить на предыдущую версию"}, (d, which) ->
                                    promptRevertToPreviousCommit(r))
                            .show();
                    return true;
                }
                if ("success".equals(r.conclusion)) {
                    String[] options = {
                            "Сохранить APK в Downloads",
                            "Выбрать папку...",
                            "Откатить на предыдущую версию"
                    };
                    new AlertDialog.Builder(ActionsActivity.this)
                            .setTitle("Сборка #" + r.id)
                            .setItems(options, (d, which) -> {
                                if (which == 0) downloadApkAndSave(r, true);
                                else if (which == 1) downloadApkAndSave(r, false);
                                else if (which == 2) promptRevertToPreviousCommit(r);
                            })
                            .show();
                    return true;
                }
                new AlertDialog.Builder(ActionsActivity.this)
                        .setTitle("Сборка #" + r.id)
                        .setItems(new String[]{"Откатить на предыдущую версию"}, (d, which) ->
                                promptRevertToPreviousCommit(r))
                        .show();
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return runs.size();
        }
    }
}
