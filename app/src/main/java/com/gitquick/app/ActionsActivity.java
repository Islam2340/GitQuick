package com.gitquick.app;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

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
            GitHubApi.WorkflowRun r = runs.get(pos);
            String msg = r.commitMsg == null ? "" : r.commitMsg.trim();
            h.tvTitle.setText(msg.isEmpty() ? r.name : msg);
            h.tvSubtitle.setVisibility(View.VISIBLE);

            String badgeText;
            int badgeColor;

            if (!"completed".equals(r.status)) {
                badgeText = "RUN";
                badgeColor = Color.parseColor("#EA580C");
                h.tvSubtitle.setText(r.name + " • идёт сборка (нажми для отмены)");
            } else if ("success".equals(r.conclusion)) {
                badgeText = "OK";
                badgeColor = Color.parseColor("#16A34A");
                h.tvSubtitle.setText(r.name + " • нажми, чтобы скачать APK");
            } else {
                badgeText = "ERR";
                badgeColor = Color.parseColor("#DC2626");
                h.tvSubtitle.setText(r.name + " • нажми, чтобы посмотреть ошибку");
            }

            h.tvIcon.setText(badgeText);
            if (h.tvIcon.getBackground() != null) {
                GradientDrawable bg = (GradientDrawable) h.tvIcon.getBackground().mutate();
                bg.setColor(badgeColor);
            }

            h.itemView.setOnClickListener(v -> onRunClicked(r));
        }

        @Override
        public int getItemCount() {
            return runs.size();
        }
    }
}
