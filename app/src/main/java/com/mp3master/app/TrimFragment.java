package com.mp3master.app;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.ReturnCode;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class TrimFragment extends Fragment {

    private AudioUtils.AudioInfo selectedAudio;
    private Uri lastSavedUri;
    private TrimEditorController editorController;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean isCancelled = new AtomicBoolean(false);
    private volatile long activeSessionId = -1;

    private final List<long[]> cutRegions = new ArrayList<>();
    private double cutPauseSec = 0.0;

    private TextView tvFileInfo, tvStatus, tvResultInfo, tvTrimCutSummary;
    private MaterialCardView cardControls, cardResult;
    private MaterialButton btnStartTrim, btnCancelTrim;
    private View layoutTrimCutBox;
    private MaterialSwitch switchFast;
    private TextInputEditText etOutputName;
    private View layoutProgress;
    private LinearProgressIndicator progressBar;

    private final ActivityResultLauncher<String[]> pickAudioLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null && getContext() != null) {
                    if (editorController != null) editorController.stopPlayback();
                    selectedAudio = AudioUtils.getAudioInfo(getContext(), uri);
                    setupTrimUi();
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_trim, container, false);

        MaterialButton btnPick = view.findViewById(R.id.btnPickTrimFile);
        tvFileInfo = view.findViewById(R.id.tvTrimFileInfo);
        cardControls = view.findViewById(R.id.cardTrimControls);
        switchFast = view.findViewById(R.id.switchTrimFast);
        etOutputName = view.findViewById(R.id.etTrimOutputName);
        btnStartTrim = view.findViewById(R.id.btnStartTrim);
        btnCancelTrim = view.findViewById(R.id.btnCancelTrim);
        layoutProgress = view.findViewById(R.id.layoutTrimProgress);
        progressBar = view.findViewById(R.id.progressTrim);
        tvStatus = view.findViewById(R.id.tvTrimStatus);
        cardResult = view.findViewById(R.id.cardTrimResult);
        tvResultInfo = view.findViewById(R.id.tvTrimResultInfo);

        editorController = new TrimEditorController(requireContext(), view);
        layoutTrimCutBox = view.findViewById(R.id.layoutTrimCutBox);
        tvTrimCutSummary = view.findViewById(R.id.tvTrimCutSummary);

        DrumPickerView drumTrimCutPause = view.findViewById(R.id.drumTrimCutPause);
        final double[] pauseVals = new double[]{0.0, 0.2, 0.4, 0.6, 0.8, 1.0};
        drumTrimCutPause.setItems(new String[]{"Встык", "Пауза 0.2с", "Пауза 0.4с", "Пауза 0.6с", "Пауза 0.8с", "Пауза 1с"}, 0);
        drumTrimCutPause.setOnValueChangedListener((idx, label) -> cutPauseSec = pauseVals[idx]);

        editorController.getTimeline().setOnSwipeCutListener((s, e) -> addCutRegion(s, e));
        view.findViewById(R.id.btnTrimUndoCut).setOnClickListener(v -> {
            if (!cutRegions.isEmpty()) {
                cutRegions.remove(cutRegions.size() - 1);
                updateCutRegionsUi();
            }
        });
        view.findViewById(R.id.btnTrimClearCuts).setOnClickListener(v -> {
            cutRegions.clear();
            updateCutRegionsUi();
        });

        btnPick.setOnClickListener(v -> pickAudioLauncher.launch(new String[]{"audio/mpeg", "audio/*"}));
        btnStartTrim.setOnClickListener(v -> startTrim());
        btnCancelTrim.setOnClickListener(v -> {
            isCancelled.set(true);
            btnCancelTrim.setEnabled(false);
            tvStatus.setText("Отмена...");
            if (activeSessionId > 0) {
                FFmpegKit.cancel(activeSessionId);
            } else {
                FFmpegKit.cancel();
            }
        });

        view.findViewById(R.id.btnTrimOpen).setOnClickListener(v -> {
            if (lastSavedUri != null && getContext() != null) {
                AudioUtils.openAudio(getContext(), lastSavedUri);
            }
        });
        view.findViewById(R.id.btnTrimShare).setOnClickListener(v -> {
            if (lastSavedUri != null && getContext() != null) {
                AudioUtils.openSaveFolder(getContext(), false);
            }
        });

        return view;
    }

    private void setupTrimUi() {
        if (selectedAudio == null || selectedAudio.durationMs < 1000) {
            Toast.makeText(getContext(), "Файл слишком короткий или повреждён", Toast.LENGTH_SHORT).show();
            return;
        }

        tvFileInfo.setText(
                selectedAudio.displayName + "\n" +
                "Длительность: " + AudioUtils.formatTimeMs(selectedAudio.durationMs) +
                "  •  Размер: " + AudioUtils.formatSize(selectedAudio.sizeBytes)
        );

        editorController.bindAudio(selectedAudio, 0L, selectedAudio.durationMs);
        etOutputName.setText(AudioUtils.stripExtension(selectedAudio.displayName) + "_cut");
        cardControls.setVisibility(View.VISIBLE);
        btnStartTrim.setEnabled(true);
        cutRegions.clear();
        updateCutRegionsUi();
        cardResult.setVisibility(View.GONE);
    }

    private void addCutRegion(long startMs, long endMs) {
        if (selectedAudio == null) return;
        if (endMs - startMs < 200L) {
            Toast.makeText(getContext(), "Выделите кусок длиннее 0.2 сек", Toast.LENGTH_SHORT).show();
            return;
        }
        List<long[]> test = new ArrayList<>(cutRegions);
        test.add(new long[]{startMs, endMs});
        List<long[]> kept = computeKeptSegments(selectedAudio.durationMs, test);
        long keptTotal = 0;
        for (long[] seg : kept) keptTotal += (seg[1] - seg[0]);
        if (kept.isEmpty() || keptTotal < 300L) {
            Toast.makeText(getContext(), "Нельзя вырезать всё аудио целиком", Toast.LENGTH_SHORT).show();
            return;
        }
        cutRegions.add(new long[]{startMs, endMs});
        updateCutRegionsUi();
        Toast.makeText(getContext(), "Кусок отмечен на вырез! Остальные части соединятся", Toast.LENGTH_SHORT).show();
    }

    private void updateCutRegionsUi() {
        if (editorController != null && editorController.getTimeline() != null) {
            editorController.getTimeline().setCutRegions(cutRegions);
        }
        boolean hasCuts = !cutRegions.isEmpty();
        if (layoutTrimCutBox != null) {
            layoutTrimCutBox.setVisibility(hasCuts ? View.VISIBLE : View.GONE);
        }
        if (switchFast != null) {
            switchFast.setVisibility(hasCuts ? View.GONE : View.VISIBLE);
        }
        if (btnStartTrim != null) {
            btnStartTrim.setText(hasCuts ? "Вырезать и соединить" : "Обрезать и сохранить");
        }
        if (hasCuts && tvTrimCutSummary != null) {
            StringBuilder sb = new StringBuilder("Вырезано кусков: ").append(cutRegions.size()).append(" (");
            for (int i = 0; i < Math.min(cutRegions.size(), 3); i++) {
                if (i > 0) sb.append(", ");
                sb.append(AudioUtils.formatTimePreciseMs(cutRegions.get(i)[0]))
                  .append("–")
                  .append(AudioUtils.formatTimePreciseMs(cutRegions.get(i)[1]));
            }
            if (cutRegions.size() > 3) sb.append("…");
            sb.append(")");
            tvTrimCutSummary.setText(sb.toString());
        }
    }

    private List<long[]> computeKeptSegments(long totalMs, List<long[]> cuts) {
        List<long[]> sorted = new ArrayList<>();
        for (long[] c : cuts) {
            long s = Math.max(0L, Math.min(totalMs, c[0]));
            long e = Math.max(s, Math.min(totalMs, c[1]));
            if (e > s) sorted.add(new long[]{s, e});
        }
        Collections.sort(sorted, Comparator.comparingLong(a -> a[0]));

        List<long[]> merged = new ArrayList<>();
        for (long[] c : sorted) {
            if (merged.isEmpty() || c[0] > merged.get(merged.size() - 1)[1]) {
                merged.add(new long[]{c[0], c[1]});
            } else {
                merged.get(merged.size() - 1)[1] = Math.max(merged.get(merged.size() - 1)[1], c[1]);
            }
        }

        List<long[]> kept = new ArrayList<>();
        long cur = 0L;
        for (long[] c : merged) {
            if (c[0] - cur >= 100L) {
                kept.add(new long[]{cur, c[0]});
            }
            cur = c[1];
        }
        if (totalMs - cur >= 100L) {
            kept.add(new long[]{cur, totalMs});
        }
        return kept;
    }

    private void startTrim() {
        if (selectedAudio == null || getContext() == null) return;
        editorController.stopPlayback();

        final boolean isCutMiddleMode = !cutRegions.isEmpty();
        final List<long[]> keptSegments = isCutMiddleMode
                ? computeKeptSegments(selectedAudio.durationMs, cutRegions)
                : new ArrayList<>();
        final double fPauseSec = cutPauseSec;

        long startMs = editorController.getStartMs();
        long endMs = editorController.getEndMs();
        long expectedDurMs;
        if (isCutMiddleMode) {
            expectedDurMs = 0L;
            for (long[] seg : keptSegments) expectedDurMs += (seg[1] - seg[0]);
            if (keptSegments.size() > 1 && fPauseSec > 0.0) {
                expectedDurMs += Math.round((keptSegments.size() - 1) * fPauseSec * 1000.0);
            }
            if (keptSegments.isEmpty() || expectedDurMs < 300L) {
                Toast.makeText(getContext(), "После вырезания не осталось аудио", Toast.LENGTH_SHORT).show();
                return;
            }
        } else {
            expectedDurMs = endMs - startMs;
            if (expectedDurMs < 300) {
                Toast.makeText(getContext(), "Выберите отрезок длиннее 0.3 сек", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        final long clipDurationMs = expectedDurMs;

        String outputName = etOutputName.getText() != null ? etOutputName.getText().toString().trim() : "";
        if (outputName.isEmpty()) {
            outputName = AudioUtils.stripExtension(selectedAudio.displayName) + "_cut";
        }
        final String finalOutputName = outputName;
        final boolean fastCopy = !isCutMiddleMode && switchFast.isChecked();
        final Context appCtx = requireContext().getApplicationContext();

        isCancelled.set(false);
        activeSessionId = -1;
        btnStartTrim.setEnabled(false);
        btnCancelTrim.setEnabled(true);
        cardResult.setVisibility(View.GONE);
        layoutProgress.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        tvStatus.setText("Подготовка файла...");
        AudioProcessingService.startTask(appCtx, "Обрезка MP3", "Подготовка файла...");

        executor.execute(() -> {
            File inputTemp = null;
            File outputTemp = null;
            try {
                inputTemp = AudioUtils.copyUriToCache(appCtx, selectedAudio.uri, "trim_in");
                if (isCancelled.get()) {
                    //noinspection ResultOfMethodCallIgnored
                    inputTemp.delete();
                    AudioProcessingService.stopTask(appCtx);
                    showCancelled();
                    return;
                }
                outputTemp = new File(appCtx.getCacheDir(), "trim_out_" + System.currentTimeMillis() + ".mp3");

                String startStr = String.format(Locale.US, "%.3f", startMs / 1000.0);
                String endStr = String.format(Locale.US, "%.3f", endMs / 1000.0);

                String[] args;
                if (isCutMiddleMode) {
                    int targetBr = selectedAudio.bitrateKbps > 0 ? selectedAudio.bitrateKbps : 192;
                    StringBuilder fc = new StringBuilder();
                    StringBuilder concatIn = new StringBuilder();
                    int totalInputs = 0;
                    String pauseStr = String.format(Locale.US, "%.1f", fPauseSec);

                    for (int i = 0; i < keptSegments.size(); i++) {
                        long[] seg = keptSegments.get(i);
                        String sStr = String.format(Locale.US, "%.3f", seg[0] / 1000.0);
                        String eStr = String.format(Locale.US, "%.3f", seg[1] / 1000.0);
                        fc.append("[0:a]atrim=start=").append(sStr).append(":end=").append(eStr)
                          .append(",asetpts=PTS-STARTPTS,aformat=sample_rates=44100:channel_layouts=stereo[a")
                          .append(i).append("];");
                        concatIn.append("[a").append(i).append("]");
                        totalInputs++;

                        if (i < keptSegments.size() - 1 && fPauseSec > 0.0) {
                            fc.append("anullsrc=r=44100:cl=stereo,atrim=0:").append(pauseStr)
                              .append(",asetpts=PTS-STARTPTS[s").append(i).append("];");
                            concatIn.append("[s").append(i).append("]");
                            totalInputs++;
                        }
                    }

                    if (totalInputs == 1) {
                        fc.append("[a0]anull[out]");
                    } else {
                        fc.append(concatIn).append("concat=n=").append(totalInputs).append(":v=0:a=1[out]");
                    }

                    args = new String[]{
                            "-y",
                            "-i", inputTemp.getAbsolutePath(),
                            "-filter_complex", fc.toString(),
                            "-map", "[out]",
                            "-c:a", "libmp3lame",
                            "-b:a", targetBr + "k",
                            "-map_metadata", "0",
                            outputTemp.getAbsolutePath()
                    };
                } else if (fastCopy) {
                    args = new String[]{
                            "-y",
                            "-ss", startStr,
                            "-to", endStr,
                            "-i", inputTemp.getAbsolutePath(),
                            "-vn",
                            "-c:a", "copy",
                            "-map_metadata", "0",
                            outputTemp.getAbsolutePath()
                    };
                } else {
                    int targetBr = selectedAudio.bitrateKbps > 0 ? selectedAudio.bitrateKbps : 192;
                    args = new String[]{
                            "-y",
                            "-ss", startStr,
                            "-to", endStr,
                            "-i", inputTemp.getAbsolutePath(),
                            "-vn",
                            "-c:a", "libmp3lame",
                            "-b:a", targetBr + "k",
                            "-map_metadata", "0",
                            outputTemp.getAbsolutePath()
                    };
                }

                final File finalInput = inputTemp;
                final File finalOutput = outputTemp;
                final long[] lastNotifMs = {0L};

                runUi(() -> {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(0);
                    tvStatus.setText("Обрезка: 0%");
                });

                var session = FFmpegKit.executeWithArgumentsAsync(args,
                        s -> {
                            activeSessionId = -1;
                            AudioProcessingService.stopTask(appCtx);
                            if (isCancelled.get() || ReturnCode.isCancel(s.getReturnCode())) {
                                showCancelled();
                            } else if (ReturnCode.isSuccess(s.getReturnCode())) {
                                try {
                                    long newSize = finalOutput.length();
                                    AudioUtils.SaveResult res = AudioUtils.saveMp3Output(appCtx, finalOutput, finalOutputName);
                                    lastSavedUri = res.uri;
                                    runUi(() -> {
                                        layoutProgress.setVisibility(View.GONE);
                                        btnStartTrim.setEnabled(true);
                                        cardResult.setVisibility(View.VISIBLE);
                                        tvResultInfo.setText(
                                                "Готово! Сохранено в " + res.displayPath + "\n" +
                                                "Длительность: " + AudioUtils.formatTimePreciseMs(clipDurationMs) +
                                                "  •  Размер: " + AudioUtils.formatSize(newSize)
                                        );
                                    });
                                } catch (Exception e) {
                                    showError("Ошибка сохранения: " + e.getMessage());
                                }
                            } else {
                                showError("Ошибка FFmpeg при обрезке");
                            }
                            //noinspection ResultOfMethodCallIgnored
                            finalInput.delete();
                            //noinspection ResultOfMethodCallIgnored
                            finalOutput.delete();
                        },
                        log -> {},
                        statistics -> {
                            if (clipDurationMs > 0 && !isCancelled.get()) {
                                int pct = (int) Math.min(99, Math.round((statistics.getTime() / clipDurationMs) * 100.0));
                                runUi(() -> {
                                    progressBar.setProgress(pct);
                                    tvStatus.setText("Обрезка: " + pct + "%");
                                });
                                long now = System.currentTimeMillis();
                                if (now - lastNotifMs[0] > 500) {
                                    lastNotifMs[0] = now;
                                    AudioProcessingService.updateProgress(appCtx, "Обрезка MP3", "Обрезка: " + pct + "%", pct, false);
                                }
                            }
                        }
                );
                activeSessionId = session.getSessionId();
            } catch (Exception e) {
                activeSessionId = -1;
                AudioProcessingService.stopTask(appCtx);
                if (inputTemp != null) //noinspection ResultOfMethodCallIgnored
                    inputTemp.delete();
                if (outputTemp != null) //noinspection ResultOfMethodCallIgnored
                    outputTemp.delete();
                showError("Ошибка чтения файла: " + e.getMessage());
            }
        });
    }

    private void showCancelled() {
        runUi(() -> {
            layoutProgress.setVisibility(View.GONE);
            btnStartTrim.setEnabled(true);
            btnCancelTrim.setEnabled(true);
            Toast.makeText(getContext(), "Обрезка отменена", Toast.LENGTH_SHORT).show();
        });
    }

    private void showError(String msg) {
        runUi(() -> {
            layoutProgress.setVisibility(View.GONE);
            btnStartTrim.setEnabled(true);
            btnCancelTrim.setEnabled(true);
            Toast.makeText(getContext(), msg, Toast.LENGTH_LONG).show();
        });
    }

    private void runUi(Runnable r) {
        if (isAdded() && getActivity() != null) {
            getActivity().runOnUiThread(r);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (editorController != null) editorController.stopPlayback();
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden && editorController != null) {
            editorController.stopPlayback();
        }
    }
}
