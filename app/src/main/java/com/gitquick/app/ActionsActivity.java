package com.gitquick.app;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ArrayAdapter;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
    private final List<GitHubApi.WorkflowItem> workflows = new ArrayList<>();
    private final List<GitHubApi.BranchItem> branches = new ArrayList<>();
    private RunsAdapter adapter;

    private boolean selectionMode = false;
    private final Set<Long> selectedRunIds = new LinkedHashSet<>();
    private CharSequence originalRefreshText = "↻";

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
        tvTitle.setOnClickListener(v -> openStorageManagerDialog());

        adapter = new RunsAdapter();
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);

        btnCancelRun.setOnClickListener(v -> {
            if (selectionMode) {
                exitSelectionMode();
                return;
            }
            GitHubApi.WorkflowRun active = findFirstActiveRun();
            if (active != null) {
                confirmCancelRun(active);
            }
        });
        btnRunWorkflow.setOnClickListener(v -> {
            if (selectionMode) {
                confirmDeleteSelectedRuns();
            } else {
                openManualWorkflowDialog();
            }
        });
        originalRefreshText = btnRefreshActions.getText();
        btnRefreshActions.setOnClickListener(v -> {
            if (selectionMode) {
                toggleSelectAllRuns();
            } else {
                loadRuns(false);
            }
        });

        setupPulseAnimation();
        loadRuns(false);
        prefetchWorkflowsAndBranches();
        if (getIntent().getBooleanExtra("open_storage", false)) {
            recyclerView.post(this::openStorageManagerDialog);
        }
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

    private void prefetchWorkflowsAndBranches() {
        if (api == null || repo == null || repo.isEmpty()) return;
        api.getWorkflows(repo, new GitHubApi.Callback<List<GitHubApi.WorkflowItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.WorkflowItem> list) {
                workflows.clear();
                workflows.addAll(list);
            }

            @Override
            public void onError(String error) {}
        });
        api.getBranches(repo, new GitHubApi.Callback<List<GitHubApi.BranchItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.BranchItem> list) {
                branches.clear();
                branches.addAll(list);
            }

            @Override
            public void onError(String error) {}
        });
    }

    private void openManualWorkflowDialog() {
        if (api == null || repo == null || repo.isEmpty()) return;

        if (workflows.isEmpty() || branches.isEmpty()) {
            progressBar.setVisibility(View.VISIBLE);
            api.getWorkflows(repo, new GitHubApi.Callback<List<GitHubApi.WorkflowItem>>() {
                @Override
                public void onSuccess(List<GitHubApi.WorkflowItem> wfList) {
                    workflows.clear();
                    workflows.addAll(wfList);
                    api.getBranches(repo, new GitHubApi.Callback<List<GitHubApi.BranchItem>>() {
                        @Override
                        public void onSuccess(List<GitHubApi.BranchItem> brList) {
                            progressBar.setVisibility(View.GONE);
                            branches.clear();
                            branches.addAll(brList);
                            showWorkflowDispatchDialog();
                        }

                        @Override
                        public void onError(String error) {
                            progressBar.setVisibility(View.GONE);
                            showWorkflowDispatchDialog();
                        }
                    });
                }

                @Override
                public void onError(String error) {
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                }
            });
            return;
        }

        showWorkflowDispatchDialog();
    }

    private void showWorkflowDispatchDialog() {
        List<GitHubApi.WorkflowItem> selectableWorkflows = new ArrayList<>();
        for (GitHubApi.WorkflowItem wf : workflows) {
            if ("active".equalsIgnoreCase(wf.state)) {
                selectableWorkflows.add(wf);
            }
        }
        if (selectableWorkflows.isEmpty()) {
            selectableWorkflows.addAll(workflows);
        }

        if (selectableWorkflows.isEmpty() && !runs.isEmpty() && runs.get(0).workflowId != 0L) {
            selectableWorkflows.add(new GitHubApi.WorkflowItem(
                    runs.get(0).workflowId,
                    runs.get(0).name,
                    "",
                    "active"
            ));
        }

        if (selectableWorkflows.isEmpty()) {
            Toast.makeText(this, "В репозитории не найдены workflow (.github/workflows/*.yml)", Toast.LENGTH_LONG).show();
            return;
        }

        List<String> branchNames = new ArrayList<>();
        for (GitHubApi.BranchItem b : branches) {
            if (!branchNames.contains(b.name)) {
                branchNames.add(b.name);
            }
        }
        if (!runs.isEmpty() && runs.get(0).headBranch != null && !runs.get(0).headBranch.isEmpty()
                && !branchNames.contains(runs.get(0).headBranch)) {
            branchNames.add(0, runs.get(0).headBranch);
        }
        if (!branchNames.contains("main")) {
            branchNames.add("main");
        }

        int defaultWfIdx = 0;
        if (!runs.isEmpty() && runs.get(0).workflowId != 0L) {
            for (int i = 0; i < selectableWorkflows.size(); i++) {
                if (selectableWorkflows.get(i).id == runs.get(0).workflowId) {
                    defaultWfIdx = i;
                    break;
                }
            }
        }

        final int[] selectedWfIndex = {defaultWfIdx};
        final String[] selectedBranch = {branchNames.get(0)};
        final Runnable[] syncWhisperUiHolder = new Runnable[1];

        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * d);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, (int) (10 * d), pad, (int) (4 * d));

        TextView tvWfLabel = new TextView(this);
        tvWfLabel.setText("Выберите workflow");
        tvWfLabel.setTextSize(12f);
        tvWfLabel.setTextColor(getColor(R.color.text_secondary));
        tvWfLabel.setPadding(0, 0, 0, (int) (6 * d));
        container.addView(tvWfLabel);

        final List<LinearLayout> wfCards = new ArrayList<>();
        final List<TextView> wfChecks = new ArrayList<>();

        for (int i = 0; i < selectableWorkflows.size(); i++) {
            final int idx = i;
            GitHubApi.WorkflowItem wf = selectableWorkflows.get(i);
            boolean active = (i == selectedWfIndex[0]);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding((int) (12 * d), (int) (10 * d), (int) (12 * d), (int) (10 * d));

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, 0, (int) (8 * d));
            card.setLayoutParams(clp);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(10 * d);
            bg.setColor(active ? getColor(R.color.pill_build_bg) : getColor(R.color.bg_card));
            bg.setStroke((int) ((active ? 1.5f : 1f) * d),
                    active ? Color.parseColor("#3B82F6") : getColor(R.color.bg_card_stroke));
            card.setBackground(bg);

            TextView check = new TextView(this);
            check.setText(active ? "✓" : "○");
            check.setTextSize(14f);
            check.setTypeface(Typeface.DEFAULT_BOLD);
            check.setTextColor(active ? Color.parseColor("#60A5FA") : getColor(R.color.text_secondary));
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                    (int) (24 * d), ViewGroup.LayoutParams.WRAP_CONTENT);
            check.setLayoutParams(chLp);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvName = new TextView(this);
            tvName.setText(wf.name);
            tvName.setTextSize(14f);
            tvName.setTypeface(Typeface.DEFAULT_BOLD);
            tvName.setTextColor(getColor(R.color.text_primary));
            tvName.setSingleLine(true);
            tvName.setEllipsize(TextUtils.TruncateAt.END);

            TextView tvSub = new TextView(this);
            tvSub.setText(wf.path.isEmpty() ? ("ID: " + wf.id) : wf.path);
            tvSub.setTextSize(11f);
            tvSub.setTextColor(getColor(R.color.text_secondary));
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.MIDDLE);

            textCol.addView(tvName);
            textCol.addView(tvSub);

            card.addView(check);
            card.addView(textCol);

            wfCards.add(card);
            wfChecks.add(check);

            card.setOnClickListener(v -> {
                selectedWfIndex[0] = idx;
                for (int k = 0; k < wfCards.size(); k++) {
                    boolean isSel = (k == idx);
                    GradientDrawable kBg = new GradientDrawable();
                    kBg.setCornerRadius(10 * d);
                    kBg.setColor(isSel ? getColor(R.color.pill_build_bg) : getColor(R.color.bg_card));
                    kBg.setStroke((int) ((isSel ? 1.5f : 1f) * d),
                            isSel ? Color.parseColor("#3B82F6") : getColor(R.color.bg_card_stroke));
                    wfCards.get(k).setBackground(kBg);
                    wfChecks.get(k).setText(isSel ? "✓" : "○");
                    wfChecks.get(k).setTextColor(isSel ? Color.parseColor("#60A5FA") : getColor(R.color.text_secondary));
                }
                if (syncWhisperUiHolder[0] != null) syncWhisperUiHolder[0].run();
            });

            container.addView(card);
        }

        TextView tvBranchLabel = new TextView(this);
        tvBranchLabel.setText("Ветка (Ref)");
        tvBranchLabel.setTextSize(12f);
        tvBranchLabel.setTextColor(getColor(R.color.text_secondary));
        tvBranchLabel.setPadding(0, (int) (4 * d), 0, (int) (6 * d));
        container.addView(tvBranchLabel);

        HorizontalScrollView hsvBranches = new HorizontalScrollView(this);
        hsvBranches.setHorizontalScrollBarEnabled(false);
        LinearLayout branchRow = new LinearLayout(this);
        branchRow.setOrientation(LinearLayout.HORIZONTAL);
        hsvBranches.addView(branchRow);

        final List<TextView> branchChips = new ArrayList<>();
        for (int i = 0; i < branchNames.size(); i++) {
            final String br = branchNames.get(i);
            boolean isSel = br.equals(selectedBranch[0]);

            TextView chip = new TextView(this);
            chip.setText((isSel ? "✓ " : "") + br);
            chip.setTextSize(12f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setSingleLine(true);
            chip.setPadding((int) (12 * d), (int) (7 * d), (int) (12 * d), (int) (7 * d));

            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipLp.setMarginEnd((int) (8 * d));
            chip.setLayoutParams(chipLp);

            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setCornerRadius(16 * d);
            chipBg.setColor(isSel ? Color.parseColor("#2563EB") : getColor(R.color.bg_card));
            chipBg.setStroke((int) (1 * d), isSel ? Color.parseColor("#3B82F6") : getColor(R.color.bg_card_stroke));
            chip.setBackground(chipBg);
            chip.setTextColor(isSel ? Color.WHITE : getColor(R.color.text_primary));

            chip.setOnClickListener(v -> {
                selectedBranch[0] = br;
                for (int k = 0; k < branchChips.size(); k++) {
                    String bName = branchNames.get(k);
                    boolean activeChip = bName.equals(selectedBranch[0]);
                    TextView ch = branchChips.get(k);
                    ch.setText((activeChip ? "✓ " : "") + bName);
                    GradientDrawable chBg = new GradientDrawable();
                    chBg.setCornerRadius(16 * d);
                    chBg.setColor(activeChip ? Color.parseColor("#2563EB") : getColor(R.color.bg_card));
                    chBg.setStroke((int) (1 * d), activeChip ? Color.parseColor("#3B82F6") : getColor(R.color.bg_card_stroke));
                    ch.setBackground(chBg);
                    ch.setTextColor(activeChip ? Color.WHITE : getColor(R.color.text_primary));
                }
            });

            branchChips.add(chip);
            branchRow.addView(chip);
        }
        container.addView(hsvBranches);

        TextView tvInputsLabel = new TextView(this);
        tvInputsLabel.setText("Inputs JSON (необязательно)");
        tvInputsLabel.setTextSize(12f);
        tvInputsLabel.setTextColor(getColor(R.color.text_secondary));
        tvInputsLabel.setPadding(0, (int) (10 * d), 0, (int) (4 * d));
        container.addView(tvInputsLabel);

        EditText etInputs = new EditText(this);
        etInputs.setHint("Например: {\"tag\":\"audio-latest\"}");
        etInputs.setTextSize(12f);
        etInputs.setSingleLine(true);
        container.addView(etInputs);

        // Whisper preset UI (shown automatically when whisper workflow is selected)
        final LinearLayout whisperBox = new LinearLayout(this);
        whisperBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wbLp.topMargin = (int) (10 * d);
        whisperBox.setLayoutParams(wbLp);
        whisperBox.setPadding((int) (12 * d), (int) (10 * d), (int) (12 * d), (int) (10 * d));
        GradientDrawable wbBg = new GradientDrawable();
        wbBg.setCornerRadius(10 * d);
        wbBg.setColor(getColor(R.color.bg_card));
        wbBg.setStroke((int) (1 * d), getColor(R.color.bg_card_stroke));
        whisperBox.setBackground(wbBg);

        TextView tvWhisperTitle = new TextView(this);
        tvWhisperTitle.setText("Пресет Whisper (автозаполнение inputs)");
        tvWhisperTitle.setTextSize(12f);
        tvWhisperTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvWhisperTitle.setTextColor(getColor(R.color.text_primary));
        whisperBox.addView(tvWhisperTitle);

        final EditText etSurahs = new EditText(this);
        etSurahs.setHint("Суры: all, 100-114 или 3,19,106");
        etSurahs.setText("100-114");
        etSurahs.setTextSize(12f);
        etSurahs.setSingleLine(true);
        whisperBox.addView(etSurahs);

        LinearLayout modelRow = new LinearLayout(this);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        modelRow.setGravity(Gravity.CENTER_VERTICAL);
        modelRow.setPadding(0, (int) (6 * d), 0, (int) (4 * d));

        TextView tvModelLbl = new TextView(this);
        tvModelLbl.setText("Модель:");
        tvModelLbl.setTextSize(12f);
        tvModelLbl.setTextColor(getColor(R.color.text_secondary));
        tvModelLbl.setPadding(0, 0, (int) (8 * d), 0);
        modelRow.addView(tvModelLbl);

        final Spinner spModel = new Spinner(this);
        String[] models = {"small", "base", "medium"};
        ArrayAdapter<String> modelAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_dropdown_item, models);
        spModel.setAdapter(modelAdapter);
        spModel.setSelection(0);
        modelRow.addView(spModel);
        whisperBox.addView(modelRow);

        final CheckBox cbPublish = new CheckBox(this);
        cbPublish.setText("Публиковать в audio-latest и ветку audio (publish)");
        cbPublish.setChecked(true);
        cbPublish.setTextSize(12f);
        whisperBox.addView(cbPublish);

        syncWhisperUiHolder[0] = () -> {
            GitHubApi.WorkflowItem curWf = selectableWorkflows.get(selectedWfIndex[0]);
            String hay = ((curWf.name == null ? "" : curWf.name) + " " + (curWf.path == null ? "" : curWf.path)).toLowerCase(Locale.ROOT);
            boolean isWhisper = hay.contains("whisper");
            whisperBox.setVisibility(isWhisper ? View.VISIBLE : View.GONE);
            if (isWhisper) {
                String surahs = etSurahs.getText().toString().trim();
                if (surahs.isEmpty()) surahs = "all";
                String model = (String) spModel.getSelectedItem();
                boolean pub = cbPublish.isChecked();
                JSONObject preset = new JSONObject();
                try {
                    preset.put("surahs", surahs);
                    preset.put("model", model);
                    preset.put("publish", pub ? "true" : "false");
                } catch (Exception ignored) {}
                etInputs.setText(preset.toString());
            }
        };

        android.text.TextWatcher whisperWatcher = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (whisperBox.getVisibility() == View.VISIBLE) {
                    String surahs = s.toString().trim();
                    if (surahs.isEmpty()) surahs = "all";
                    String model = (String) spModel.getSelectedItem();
                    boolean pub = cbPublish.isChecked();
                    JSONObject preset = new JSONObject();
                    try {
                        preset.put("surahs", surahs);
                        preset.put("model", model);
                        preset.put("publish", pub ? "true" : "false");
                    } catch (Exception ignored) {}
                    etInputs.setText(preset.toString());
                }
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        };
        etSurahs.addTextChangedListener(whisperWatcher);
        spModel.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (whisperBox.getVisibility() == View.VISIBLE && syncWhisperUiHolder[0] != null) syncWhisperUiHolder[0].run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        cbPublish.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (whisperBox.getVisibility() == View.VISIBLE && syncWhisperUiHolder[0] != null) syncWhisperUiHolder[0].run();
        });

        container.addView(whisperBox);
        if (syncWhisperUiHolder[0] != null) syncWhisperUiHolder[0].run();

        new AlertDialog.Builder(this)
                .setTitle("Запуск workflow вручную")
                .setView(container)
                .setPositiveButton("Запустить", (d1, w) -> {
                    GitHubApi.WorkflowItem chosenWf = selectableWorkflows.get(selectedWfIndex[0]);
                    String ref = selectedBranch[0];
                    JSONObject inputsObj = null;
                    String rawInputs = etInputs.getText().toString().trim();
                    if (!rawInputs.isEmpty()) {
                        try {
                            inputsObj = new JSONObject(rawInputs);
                        } catch (Exception e) {
                            Toast.makeText(this, "Некорректный JSON в inputs", Toast.LENGTH_LONG).show();
                            return;
                        }
                    }

                    progressBar.setVisibility(View.VISIBLE);
                    api.triggerWorkflowDispatchWithInputs(repo, chosenWf.id, ref, inputsObj, new GitHubApi.Callback<Void>() {
                        @Override
                        public void onSuccess(Void result) {
                            progressBar.setVisibility(View.GONE);
                            Toast.makeText(ActionsActivity.this,
                                    "Запущен: " + chosenWf.name + " (" + ref + ")",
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
            if (!selectionMode) {
                btnCancelRun.setVisibility(View.VISIBLE);
            }
            layoutActiveBuild.setVisibility(View.VISIBLE);
            pbRingSpinner.setVisibility(View.VISIBLE);
            pbBuildActivity.setVisibility(View.VISIBLE);
            String msg = activeRun.commitMsg == null ? "" : activeRun.commitMsg.trim();
            tvActiveBuildTitle.setText("Сборка APK • авто 5с");
            tvActiveBuildSub.setText(msg.isEmpty() ? "Обновление каждые 5 сек" : msg + " • авто 5с");
            startPulseAnimation();
            scheduleNextPoll();
        } else {
            if (!selectionMode) {
                btnCancelRun.setVisibility(View.GONE);
            }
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
                    installLatestReleaseApk();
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
                    downloadLatestReleaseApkAndSave(toDownloads);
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

    private void installLatestReleaseApk() {
        progressBar.setVisibility(View.VISIBLE);
        api.getLatestReleaseApk(repo, new GitHubApi.Callback<GitHubApi.ReleaseAssetItem>() {
            @Override
            public void onSuccess(GitHubApi.ReleaseAssetItem asset) {
                File apkFile = new File(getCacheDir(), "release_" + asset.id + ".apk");
                api.downloadReleaseAsset(asset.apiUrl, apkFile, new GitHubApi.Callback<File>() {
                    @Override
                    public void onSuccess(File file) {
                        progressBar.setVisibility(View.GONE);
                        installApkFile(file);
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

    private void downloadLatestReleaseApkAndSave(boolean toDownloads) {
        api.getLatestReleaseApk(repo, new GitHubApi.Callback<GitHubApi.ReleaseAssetItem>() {
            @Override
            public void onSuccess(GitHubApi.ReleaseAssetItem asset) {
                File apkFile = new File(getCacheDir(), "release_export_" + asset.id + ".apk");
                api.downloadReleaseAsset(asset.apiUrl, apkFile, new GitHubApi.Callback<File>() {
                    @Override
                    public void onSuccess(File file) {
                        progressBar.setVisibility(View.GONE);
                        String outName = (asset.name != null && !asset.name.isEmpty())
                                ? asset.name
                                : "app-release.apk";

                        if (toDownloads) {
                            boolean saved = saveApkToDownloads(file, outName);
                            Toast.makeText(ActionsActivity.this,
                                    saved ? "Сохранено из Releases в Downloads: " + outName : "Не удалось сохранить в Downloads",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            pendingExportApkFile = file;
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

    private void installApkFile(File apkFile) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Не удалось запустить установку APK: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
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

    private void showWhisperReportDialog(GitHubApi.WorkflowRun run) {
        progressBar.setVisibility(View.VISIBLE);
        api.getArtifacts(repo, run.id, new GitHubApi.Callback<List<GitHubApi.ArtifactItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.ArtifactItem> artifacts) {
                if (artifacts.isEmpty()) {
                    tryLoadWhisperReportFromBranch(run.id, "audio");
                    return;
                }
                findWhisperReportInArtifacts(artifacts, 0, run.id);
            }

            @Override
            public void onError(String error) {
                tryLoadWhisperReportFromBranch(run.id, "audio");
            }
        });
    }

    private void tryLoadWhisperReportFromBranch(long runId, String branch) {
        api.getFileContent(repo, "REPORT_WHISPER.txt", branch, new GitHubApi.Callback<GitHubApi.FileData>() {
            @Override
            public void onSuccess(GitHubApi.FileData data) {
                progressBar.setVisibility(View.GONE);
                String text = data != null && data.text != null ? data.text : "";
                showTextReportDialog("Отчёт Whisper (ветка " + branch + ")", text);
            }

            @Override
            public void onError(String error) {
                if ("audio".equals(branch)) {
                    tryLoadWhisperReportFromBranch(runId, "main");
                } else {
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(ActionsActivity.this,
                            "REPORT_WHISPER.txt не найден ни в артефактах сборки #" + runId + ", ни в ветках audio/main",
                            Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void findWhisperReportInArtifacts(List<GitHubApi.ArtifactItem> artifacts, int index, long runId) {
        if (index >= artifacts.size()) {
            tryLoadWhisperReportFromBranch(runId, "audio");
            return;
        }
        GitHubApi.ArtifactItem art = artifacts.get(index);
        File zipFile = new File(getCacheDir(), "report_art_" + runId + "_" + art.id + ".zip");
        api.downloadArtifact(art.downloadUrl, zipFile, new GitHubApi.Callback<File>() {
            @Override
            public void onSuccess(File file) {
                String reportText = extractTextFileFromZip(file, "report_whisper.txt");
                file.delete();
                if (reportText != null) {
                    progressBar.setVisibility(View.GONE);
                    showTextReportDialog("Отчёт Whisper #" + runId, reportText);
                } else {
                    findWhisperReportInArtifacts(artifacts, index + 1, runId);
                }
            }

            @Override
            public void onError(String error) {
                findWhisperReportInArtifacts(artifacts, index + 1, runId);
            }
        });
    }

    private String extractTextFileFromZip(File zipFile, String targetNameLower) {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                String baseName = name.contains("/") ? name.substring(name.lastIndexOf('/') + 1) : name;
                if (!entry.isDirectory() && baseName.toLowerCase(Locale.ROOT).equals(targetNameLower)) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int len;
                    while ((len = zis.read(buf)) != -1) {
                        baos.write(buf, 0, len);
                    }
                    zis.closeEntry();
                    return new String(baos.toByteArray(), StandardCharsets.UTF_8);
                }
                zis.closeEntry();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void showTextReportDialog(String title, String content) {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * d);
        tv.setPadding(pad, (int) (12 * d), pad, (int) (12 * d));
        tv.setText(content.trim().isEmpty() ? "(пустой отчёт)" : content.trim());
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setTextColor(getColor(R.color.text_primary));
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("Копировать", (d1, w1) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("Whisper Report", content));
                        Toast.makeText(ActionsActivity.this, "Отчёт скопирован", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void confirmDeleteWorkflowRun(GitHubApi.WorkflowRun run) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить запуск #" + run.id + "?")
                .setMessage("Будут удалены лог и прикреплённые артефакты этого запуска.")
                .setPositiveButton("Удалить", (d, w) -> {
                    progressBar.setVisibility(View.VISIBLE);
                    api.deleteWorkflowRun(repo, run.id, new GitHubApi.Callback<Void>() {
                        @Override
                        public void onSuccess(Void result) {
                            progressBar.setVisibility(View.GONE);
                            Toast.makeText(ActionsActivity.this, "Запуск #" + run.id + " удалён", Toast.LENGTH_SHORT).show();
                            loadRuns(true);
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

    private void openStorageManagerDialog() {
        if (api == null || repo == null || repo.isEmpty()) return;
        progressBar.setVisibility(View.VISIBLE);

        api.getRepoArtifacts(repo, new GitHubApi.Callback<List<GitHubApi.RepoArtifactItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.RepoArtifactItem> artifacts) {
                api.getActionsCaches(repo, new GitHubApi.Callback<List<GitHubApi.ActionsCacheItem>>() {
                    @Override
                    public void onSuccess(List<GitHubApi.ActionsCacheItem> caches) {
                        progressBar.setVisibility(View.GONE);
                        showStorageDialogContent(artifacts, caches);
                    }

                    @Override
                    public void onError(String error) {
                        progressBar.setVisibility(View.GONE);
                        showStorageDialogContent(artifacts, new ArrayList<>());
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

    private String formatBytesMb(long bytes) {
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.1f КБ", bytes / 1024.0);
        }
        return String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0));
    }

    private long getAgeDays(String isoDate) {
        if (isoDate == null || isoDate.trim().isEmpty()) return 0L;
        try {
            SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            parser.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date date = parser.parse(isoDate);
            if (date == null) return 0L;
            long diffMs = System.currentTimeMillis() - date.getTime();
            return Math.max(0L, diffMs / (1000L * 60L * 60L * 24L));
        } catch (Exception e) {
            return 0L;
        }
    }

    private void showStorageDialogContent(List<GitHubApi.RepoArtifactItem> artifacts, List<GitHubApi.ActionsCacheItem> caches) {
        long artBytes = 0L;
        for (GitHubApi.RepoArtifactItem a : artifacts) artBytes += a.sizeInBytes;
        long cacheBytes = 0L;
        for (GitHubApi.ActionsCacheItem c : caches) cacheBytes += c.sizeInBytes;
        long totalBytes = artBytes + cacheBytes;

        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (14 * d);

        ScrollView scrollView = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, (int) (10 * d), pad, (int) (10 * d));
        scrollView.addView(root);

        // Summary card
        LinearLayout summaryCard = new LinearLayout(this);
        summaryCard.setOrientation(LinearLayout.VERTICAL);
        summaryCard.setPadding((int) (12 * d), (int) (12 * d), (int) (12 * d), (int) (12 * d));
        GradientDrawable sumBg = new GradientDrawable();
        sumBg.setCornerRadius(12 * d);
        sumBg.setColor(getColor(R.color.bg_card));
        sumBg.setStroke((int) (1 * d), getColor(R.color.bg_card_stroke));
        summaryCard.setBackground(sumBg);

        TextView tvSumTitle = new TextView(this);
        tvSumTitle.setText("Занято в этом репозитории");
        tvSumTitle.setTextSize(12f);
        tvSumTitle.setTextColor(getColor(R.color.text_secondary));

        int pct = (int) Math.min(100, (totalBytes * 100L) / (500L * 1024L * 1024L));
        TextView tvSumValue = new TextView(this);
        tvSumValue.setText(formatBytesMb(totalBytes) + " / 500 МБ (" + pct + "%)");
        tvSumValue.setTextSize(18f);
        tvSumValue.setTypeface(Typeface.DEFAULT_BOLD);
        tvSumValue.setTextColor(getColor(R.color.text_primary));
        tvSumValue.setPadding(0, (int) (2 * d), 0, (int) (6 * d));

        ProgressBar pbQuota = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbQuota.setMax(100);
        pbQuota.setProgress(pct);

        TextView tvSumSub = new TextView(this);
        tvSumSub.setText("Артефакты: " + formatBytesMb(artBytes) + " (" + artifacts.size() + " шт.) • Кэши: " + formatBytesMb(cacheBytes) + " (" + caches.size() + " шт.)");
        tvSumSub.setTextSize(11f);
        tvSumSub.setTextColor(getColor(R.color.text_secondary));
        tvSumSub.setPadding(0, (int) (6 * d), 0, 0);

        summaryCard.addView(tvSumTitle);
        summaryCard.addView(tvSumValue);
        summaryCard.addView(pbQuota);
        summaryCard.addView(tvSumSub);
        root.addView(summaryCard);

        final AlertDialog[] dialogHolder = new AlertDialog[1];
        final Set<Long> selectedArtIds = new LinkedHashSet<>();
        final Set<Long> selectedCacheIds = new LinkedHashSet<>();
        final List<CheckBox> allStorageCheckBoxes = new ArrayList<>();

        final Button btnDeleteSelected = new Button(this);
        btnDeleteSelected.setText("Удалить выбранное (0)");
        btnDeleteSelected.setTextSize(12f);
        btnDeleteSelected.setAllCaps(false);
        btnDeleteSelected.setTextColor(Color.WHITE);
        GradientDrawable delSelBg = new GradientDrawable();
        delSelBg.setCornerRadius(10 * d);
        delSelBg.setColor(Color.parseColor("#DC2626"));
        btnDeleteSelected.setBackground(delSelBg);
        LinearLayout.LayoutParams delSelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        delSelLp.topMargin = (int) (8 * d);
        btnDeleteSelected.setLayoutParams(delSelLp);
        btnDeleteSelected.setVisibility(View.GONE);

        Runnable updateSelectedBtn = () -> {
            int count = selectedArtIds.size() + selectedCacheIds.size();
            if (count > 0) {
                btnDeleteSelected.setText("Удалить выбранное (" + count + ")");
                btnDeleteSelected.setVisibility(View.VISIBLE);
            } else {
                btnDeleteSelected.setVisibility(View.GONE);
            }
        };

        btnDeleteSelected.setOnClickListener(v -> {
            int count = selectedArtIds.size() + selectedCacheIds.size();
            if (count == 0) return;
            new AlertDialog.Builder(this)
                    .setTitle("Удалить выбранное (" + count + ")?")
                    .setMessage("Артефактов: " + selectedArtIds.size() + ", кэшей: " + selectedCacheIds.size())
                    .setPositiveButton("Удалить", (d2, w2) -> {
                        if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                        List<Long> aIds = new ArrayList<>(selectedArtIds);
                        List<Long> cIds = new ArrayList<>(selectedCacheIds);
                        progressBar.setVisibility(View.VISIBLE);
                        deleteArtifactsSequentially(aIds, 0, () -> deleteCachesSequentially(cIds, 0, () -> {
                            progressBar.setVisibility(View.GONE);
                            Toast.makeText(ActionsActivity.this,
                                    "Удалено: артефактов " + aIds.size() + ", кэшей " + cIds.size(),
                                    Toast.LENGTH_LONG).show();
                            openStorageManagerDialog();
                        }));
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
        });

        // Quick cleanup buttons
        if (!artifacts.isEmpty() || !caches.isEmpty()) {
            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            brLp.topMargin = (int) (10 * d);
            btnRow.setLayoutParams(brLp);

            Button btnCleanOld = new Button(this);
            btnCleanOld.setText("Старше 7 дн.");
            btnCleanOld.setTextSize(11f);
            btnCleanOld.setAllCaps(false);
            LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            b1Lp.setMarginEnd((int) (6 * d));
            btnCleanOld.setLayoutParams(b1Lp);
            btnCleanOld.setOnClickListener(v -> {
                if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                bulkCleanupStorage(artifacts, caches, true);
            });

            Button btnCleanAll = new Button(this);
            btnCleanAll.setText("Очистить всё");
            btnCleanAll.setTextSize(11f);
            btnCleanAll.setAllCaps(false);
            btnCleanAll.setTextColor(Color.parseColor("#EF4444"));
            LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            btnCleanAll.setLayoutParams(b2Lp);
            btnCleanAll.setOnClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle("Очистить всё хранилище?")
                        .setMessage("Будут удалены все артефакты (" + artifacts.size() + ") и кэши (" + caches.size() + ") репозитория " + repo + ".")
                        .setPositiveButton("Удалить всё", (d2, w2) -> {
                            if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                            bulkCleanupStorage(artifacts, caches, false);
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            });

            Button btnSelectAllStorage = new Button(this);
            btnSelectAllStorage.setText("Выделить все");
            btnSelectAllStorage.setTextSize(11f);
            btnSelectAllStorage.setAllCaps(false);
            LinearLayout.LayoutParams bSelLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bSelLp.topMargin = (int) (6 * d);
            btnSelectAllStorage.setLayoutParams(bSelLp);
            btnSelectAllStorage.setOnClickListener(v -> {
                boolean allChecked = !allStorageCheckBoxes.isEmpty();
                for (CheckBox cb : allStorageCheckBoxes) {
                    if (!cb.isChecked()) {
                        allChecked = false;
                        break;
                    }
                }
                boolean targetState = !allChecked;
                for (CheckBox cb : allStorageCheckBoxes) {
                    cb.setChecked(targetState);
                }
                btnSelectAllStorage.setText(targetState ? "Снять выделение" : "Выделить все");
            });

            btnRow.addView(btnCleanOld);
            btnRow.addView(btnCleanAll);
            root.addView(btnRow);
            root.addView(btnSelectAllStorage);
            root.addView(btnDeleteSelected);
        }

        // Artifacts section
        TextView tvArtHeader = new TextView(this);
        tvArtHeader.setText("АРТЕФАКТЫ СБОРОК (" + artifacts.size() + ")");
        tvArtHeader.setTextSize(11f);
        tvArtHeader.setTypeface(Typeface.DEFAULT_BOLD);
        tvArtHeader.setTextColor(getColor(R.color.text_secondary));
        tvArtHeader.setPadding(0, (int) (14 * d), 0, (int) (6 * d));
        root.addView(tvArtHeader);

        if (artifacts.isEmpty()) {
            TextView tvEmpty = new TextView(this);
            tvEmpty.setText("Артефактов нет");
            tvEmpty.setTextSize(12f);
            tvEmpty.setTextColor(getColor(R.color.text_secondary));
            root.addView(tvEmpty);
        } else {
            for (GitHubApi.RepoArtifactItem art : artifacts) {
                long days = getAgeDays(art.createdAt);
                String sub = (art.workflowRunId > 0 ? "Сборка #" + art.workflowRunId + " • " : "")
                        + (days == 0 ? "сегодня" : days + " дн. назад")
                        + " • " + formatBytesMb(art.sizeInBytes);
                root.addView(createStorageRow(art.name, sub, allStorageCheckBoxes,
                        checked -> {
                            if (checked) selectedArtIds.add(art.id);
                            else selectedArtIds.remove(art.id);
                            updateSelectedBtn.run();
                        },
                        () -> {
                            if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                            progressBar.setVisibility(View.VISIBLE);
                            api.deleteArtifact(repo, art.id, new GitHubApi.Callback<Void>() {
                                @Override
                                public void onSuccess(Void result) {
                                    progressBar.setVisibility(View.GONE);
                                    Toast.makeText(ActionsActivity.this, "Артефакт удалён", Toast.LENGTH_SHORT).show();
                                    openStorageManagerDialog();
                                }

                                @Override
                                public void onError(String error) {
                                    progressBar.setVisibility(View.GONE);
                                    Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                                }
                            });
                        }));
            }
        }

        // Caches section
        TextView tvCacheHeader = new TextView(this);
        tvCacheHeader.setText("КЭШИ СБОРЩИКА (" + caches.size() + ")");
        tvCacheHeader.setTextSize(11f);
        tvCacheHeader.setTypeface(Typeface.DEFAULT_BOLD);
        tvCacheHeader.setTextColor(getColor(R.color.text_secondary));
        tvCacheHeader.setPadding(0, (int) (14 * d), 0, (int) (6 * d));
        root.addView(tvCacheHeader);

        if (caches.isEmpty()) {
            TextView tvEmptyC = new TextView(this);
            tvEmptyC.setText("Кэшей нет");
            tvEmptyC.setTextSize(12f);
            tvEmptyC.setTextColor(getColor(R.color.text_secondary));
            root.addView(tvEmptyC);
        } else {
            for (GitHubApi.ActionsCacheItem cache : caches) {
                long days = getAgeDays(cache.lastAccessedAt.isEmpty() ? cache.createdAt : cache.lastAccessedAt);
                String sub = (days == 0 ? "сегодня" : days + " дн. назад") + " • " + formatBytesMb(cache.sizeInBytes);
                root.addView(createStorageRow(cache.key, sub, allStorageCheckBoxes,
                        checked -> {
                            if (checked) selectedCacheIds.add(cache.id);
                            else selectedCacheIds.remove(cache.id);
                            updateSelectedBtn.run();
                        },
                        () -> {
                            if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                            progressBar.setVisibility(View.VISIBLE);
                            api.deleteActionsCache(repo, cache.id, new GitHubApi.Callback<Void>() {
                                @Override
                                public void onSuccess(Void result) {
                                    progressBar.setVisibility(View.GONE);
                                    Toast.makeText(ActionsActivity.this, "Кэш удалён", Toast.LENGTH_SHORT).show();
                                    openStorageManagerDialog();
                                }

                                @Override
                                public void onError(String error) {
                                    progressBar.setVisibility(View.GONE);
                                    Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
                                }
                            });
                        }));
            }
        }

        TextView tvTip = new TextView(this);
        tvTip.setText("GitHub очищает артефакты сам через 90 дней, но ручное удаление мгновенно освобождает бесплатные 500 МБ.");
        tvTip.setTextSize(11f);
        tvTip.setTextColor(getColor(R.color.text_secondary));
        tvTip.setPadding(0, (int) (12 * d), 0, 0);
        root.addView(tvTip);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Хранилище & Артефакты")
                .setView(scrollView)
                .setPositiveButton("Закрыть", null)
                .create();
        dialogHolder[0] = dialog;
        dialog.show();
    }

    private interface OnCheckedToggle {
        void onToggle(boolean checked);
    }

    private View createStorageRow(String title, String subtitle, List<CheckBox> checkBoxList, OnCheckedToggle onToggle, Runnable onDelete) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) (6 * d), (int) (8 * d), (int) (6 * d), (int) (8 * d));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (6 * d);
        row.setLayoutParams(lp);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(10 * d);
        bg.setColor(getColor(R.color.bg_card));
        bg.setStroke((int) (1 * d), getColor(R.color.bg_card_stroke));
        row.setBackground(bg);

        CheckBox cb = new CheckBox(this);
        if (checkBoxList != null) checkBoxList.add(cb);
        cb.setOnCheckedChangeListener((buttonView, isChecked) -> {
            GradientDrawable rBg = new GradientDrawable();
            rBg.setCornerRadius(10 * d);
            rBg.setColor(isChecked ? getColor(R.color.pill_build_bg) : getColor(R.color.bg_card));
            rBg.setStroke((int) ((isChecked ? 1.5f : 1f) * d),
                    isChecked ? Color.parseColor("#DC2626") : getColor(R.color.bg_card_stroke));
            row.setBackground(rBg);
            onToggle.onToggle(isChecked);
        });

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvT = new TextView(this);
        tvT.setText(title);
        tvT.setTextSize(13f);
        tvT.setTypeface(Typeface.DEFAULT_BOLD);
        tvT.setTextColor(getColor(R.color.text_primary));
        tvT.setSingleLine(true);
        tvT.setEllipsize(TextUtils.TruncateAt.MIDDLE);

        TextView tvS = new TextView(this);
        tvS.setText(subtitle);
        tvS.setTextSize(11f);
        tvS.setTextColor(getColor(R.color.text_secondary));
        tvS.setSingleLine(true);
        tvS.setEllipsize(TextUtils.TruncateAt.END);

        textCol.addView(tvT);
        textCol.addView(tvS);

        Button btnDel = new Button(this);
        btnDel.setText("✕");
        btnDel.setTextSize(12f);
        btnDel.setTextColor(Color.parseColor("#EF4444"));
        btnDel.setBackgroundColor(Color.TRANSPARENT);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams((int) (36 * d), (int) (36 * d));
        btnDel.setLayoutParams(dlp);
        btnDel.setOnClickListener(v -> onDelete.run());

        row.setOnClickListener(v -> cb.setChecked(!cb.isChecked()));

        row.addView(cb);
        row.addView(textCol);
        row.addView(btnDel);
        return row;
    }

    private void bulkCleanupStorage(List<GitHubApi.RepoArtifactItem> artifacts, List<GitHubApi.ActionsCacheItem> caches, boolean onlyOlderThan7Days) {
        List<Long> artIds = new ArrayList<>();
        for (GitHubApi.RepoArtifactItem a : artifacts) {
            if (!onlyOlderThan7Days || getAgeDays(a.createdAt) >= 7) {
                artIds.add(a.id);
            }
        }
        List<Long> cacheIds = new ArrayList<>();
        for (GitHubApi.ActionsCacheItem c : caches) {
            String dt = c.lastAccessedAt.isEmpty() ? c.createdAt : c.lastAccessedAt;
            if (!onlyOlderThan7Days || getAgeDays(dt) >= 7) {
                cacheIds.add(c.id);
            }
        }

        if (artIds.isEmpty() && cacheIds.isEmpty()) {
            Toast.makeText(this, onlyOlderThan7Days ? "Нет элементов старше 7 дней" : "Хранилище уже пустое", Toast.LENGTH_SHORT).show();
            return;
        }

        progressBar.setVisibility(View.VISIBLE);
        deleteArtifactsSequentially(artIds, 0, () -> deleteCachesSequentially(cacheIds, 0, () -> {
            progressBar.setVisibility(View.GONE);
            Toast.makeText(ActionsActivity.this,
                    "Удалено: артефактов " + artIds.size() + ", кэшей " + cacheIds.size(),
                    Toast.LENGTH_LONG).show();
            openStorageManagerDialog();
        }));
    }

    private void deleteArtifactsSequentially(List<Long> ids, int index, Runnable onDone) {
        if (index >= ids.size()) {
            if (onDone != null) onDone.run();
            return;
        }
        api.deleteArtifact(repo, ids.get(index), new GitHubApi.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                deleteArtifactsSequentially(ids, index + 1, onDone);
            }

            @Override
            public void onError(String error) {
                deleteArtifactsSequentially(ids, index + 1, onDone);
            }
        });
    }

    private void deleteCachesSequentially(List<Long> ids, int index, Runnable onDone) {
        if (index >= ids.size()) {
            if (onDone != null) onDone.run();
            return;
        }
        api.deleteActionsCache(repo, ids.get(index), new GitHubApi.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                deleteCachesSequentially(ids, index + 1, onDone);
            }

            @Override
            public void onError(String error) {
                deleteCachesSequentially(ids, index + 1, onDone);
            }
        });
    }

    private void enterSelectionMode(GitHubApi.WorkflowRun initialRun) {
        selectionMode = true;
        selectedRunIds.clear();
        if (initialRun != null) {
            selectedRunIds.add(initialRun.id);
        }
        updateSelectionUi();
        adapter.notifyDataSetChanged();
    }

    private void exitSelectionMode() {
        if (!selectionMode && selectedRunIds.isEmpty()) return;
        selectionMode = false;
        selectedRunIds.clear();
        updateSelectionUi();
        adapter.notifyDataSetChanged();
    }

    private void toggleRunSelection(GitHubApi.WorkflowRun run) {
        if (selectedRunIds.contains(run.id)) {
            selectedRunIds.remove(run.id);
        } else {
            selectedRunIds.add(run.id);
        }
        if (selectedRunIds.isEmpty()) {
            exitSelectionMode();
        } else {
            updateSelectionUi();
            adapter.notifyDataSetChanged();
        }
    }

    private void toggleSelectAllRuns() {
        List<Long> completedIds = new ArrayList<>();
        for (GitHubApi.WorkflowRun r : runs) {
            if ("completed".equals(r.status)) {
                completedIds.add(r.id);
            }
        }
        if (completedIds.isEmpty()) return;

        boolean allSelected = true;
        for (Long id : completedIds) {
            if (!selectedRunIds.contains(id)) {
                allSelected = false;
                break;
            }
        }

        if (allSelected) {
            selectedRunIds.clear();
            exitSelectionMode();
        } else {
            selectedRunIds.clear();
            selectedRunIds.addAll(completedIds);
            updateSelectionUi();
            adapter.notifyDataSetChanged();
        }
    }

    private void updateSelectionUi() {
        if (selectionMode) {
            tvTitle.setText("Выбрано: " + selectedRunIds.size());
            btnCancelRun.setVisibility(View.VISIBLE);
            btnCancelRun.setText("✕ Отмена");
            btnRunWorkflow.setText("Удалить (" + selectedRunIds.size() + ")");
            btnRefreshActions.setText("Все");
        } else {
            tvTitle.setText("Actions: " + repo);
            btnCancelRun.setText("✕ Стоп");
            btnRunWorkflow.setText("▶ Сборка");
            btnRefreshActions.setText(originalRefreshText);
            updateActiveBuildBanner();
        }
    }

    private void confirmDeleteSelectedRuns() {
        if (selectedRunIds.isEmpty()) return;
        List<Long> idsToDelete = new ArrayList<>(selectedRunIds);
        new AlertDialog.Builder(this)
                .setTitle("Удалить выбранные запуски (" + idsToDelete.size() + ")?")
                .setMessage("Логи и прикреплённые артефакты выбранных сборок будут удалены.")
                .setPositiveButton("Удалить", (d, w) -> {
                    exitSelectionMode();
                    progressBar.setVisibility(View.VISIBLE);
                    deleteRunsSequentially(idsToDelete, 0);
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void deleteRunsSequentially(List<Long> ids, int index) {
        if (index >= ids.size()) {
            progressBar.setVisibility(View.GONE);
            Toast.makeText(ActionsActivity.this, "Удалено запусков: " + ids.size(), Toast.LENGTH_SHORT).show();
            loadRuns(true);
            return;
        }
        api.deleteWorkflowRun(repo, ids.get(index), new GitHubApi.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                deleteRunsSequentially(ids, index + 1);
            }

            @Override
            public void onError(String error) {
                deleteRunsSequentially(ids, index + 1);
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

            boolean isChecked = selectionMode && selectedRunIds.contains(r.id);
            h.tvIcon.setText(isChecked ? "✓" : badgeText);
            if (h.tvIcon.getBackground() != null) {
                GradientDrawable bg = (GradientDrawable) h.tvIcon.getBackground().mutate();
                bg.setColor(isChecked ? Color.parseColor("#DC2626") : badgeColor);
            }

            if (h.itemView.getBackground() != null) {
                GradientDrawable cardBg = (GradientDrawable) h.itemView.getBackground().mutate();
                float d = getResources().getDisplayMetrics().density;
                if (isChecked) {
                    cardBg.setColor(getColor(R.color.pill_build_bg));
                    cardBg.setStroke((int) (2 * d), Color.parseColor("#DC2626"));
                } else {
                    cardBg.setColor(getColor(R.color.bg_card));
                    cardBg.setStroke((int) (1 * d), getColor(R.color.bg_card_stroke));
                }
            }

            h.itemView.setOnClickListener(v -> {
                if (selectionMode) {
                    toggleRunSelection(r);
                } else {
                    onRunClicked(r);
                }
            });
            h.itemView.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                if (selectionMode) {
                    toggleRunSelection(r);
                    return true;
                }
                if (!"completed".equals(r.status)) {
                    new AlertDialog.Builder(ActionsActivity.this)
                            .setTitle("Сборка #" + r.id)
                            .setItems(new String[]{
                                    "Откатить на предыдущую версию",
                                    "Хранилище и очистка"
                            }, (d, which) -> {
                                if (which == 0) promptRevertToPreviousCommit(r);
                                else openStorageManagerDialog();
                            })
                            .show();
                    return true;
                }
                if ("success".equals(r.conclusion)) {
                    String[] options = {
                            "Отчёт Whisper (REPORT_WHISPER.txt)",
                            "Выбрать несколько для удаления",
                            "Сохранить APK в Downloads",
                            "Выбрать папку...",
                            "Откатить на предыдущую версию",
                            "Удалить запуск целиком",
                            "Хранилище и очистка"
                    };
                    new AlertDialog.Builder(ActionsActivity.this)
                            .setTitle("Сборка #" + r.id)
                            .setItems(options, (d, which) -> {
                                if (which == 0) showWhisperReportDialog(r);
                                else if (which == 1) enterSelectionMode(r);
                                else if (which == 2) downloadApkAndSave(r, true);
                                else if (which == 3) downloadApkAndSave(r, false);
                                else if (which == 4) promptRevertToPreviousCommit(r);
                                else if (which == 5) confirmDeleteWorkflowRun(r);
                                else if (which == 6) openStorageManagerDialog();
                            })
                            .show();
                    return true;
                }
                new AlertDialog.Builder(ActionsActivity.this)
                        .setTitle("Сборка #" + r.id)
                        .setItems(new String[]{
                                "Выбрать несколько для удаления",
                                "Откатить на предыдущую версию",
                                "Удалить запуск целиком",
                                "Хранилище и очистка"
                        }, (d, which) -> {
                            if (which == 0) enterSelectionMode(r);
                            else if (which == 1) promptRevertToPreviousCommit(r);
                            else if (which == 2) confirmDeleteWorkflowRun(r);
                            else openStorageManagerDialog();
                        })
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