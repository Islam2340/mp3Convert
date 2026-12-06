package com.mp3master.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.ReturnCode;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class VideoFragment extends Fragment {

    private static final int ASPECT_ORIG = 0;
    private static final int ASPECT_16_9 = 1;
    private static final int ASPECT_9_16 = 2;
    private static final int ASPECT_1_1 = 3;
    private static final int ASPECT_4_5 = 4;

    private static final int FILL_BLUR = 0;
    private static final int FILL_CROP = 1;
    private static final int FILL_PAD = 2;

    private static final int AUDIO_ORIG = 0;
    private static final int AUDIO_MUTE = 1;
    private static final int AUDIO_CUSTOM = 2;
    private static final int AUDIO_MIX = 3;

    // Retained across theme switches (Activity recreation)
    private static class UndoState {
        final List<AudioUtils.VideoInfo> snapshot;
        final int activeIdx;

        UndoState(List<AudioUtils.VideoInfo> src, int idx) {
            this.snapshot = new ArrayList<>();
            for (AudioUtils.VideoInfo c : src) this.snapshot.add(c.copy());
            this.activeIdx = idx;
        }
    }

    private static final List<AudioUtils.VideoInfo> clips = new ArrayList<>();
    private static final Deque<UndoState> undoStack = new ArrayDeque<>();
    private static int activeClipIndex = 0;
    private static Uri customAudioUri;
    private static String customAudioName;
    private static int aspectMode = ASPECT_ORIG;
    private static boolean manualCropEnabled = false;
    private static float cropLeft = 0.08f, cropTop = 0.08f, cropRight = 0.92f, cropBottom = 0.92f;
    private static String overlayText = "";
    private static int overlayTextColor = Color.WHITE;
    private static int overlayTextStyle = VideoTextOverlayView.STYLE_OUTLINE;
    private static float overlayTextSizeFrac = 0.08f;
    private static float overlayTextX = 0.5f;
    private static float overlayTextY = 0.80f;
    private static float overlayTextRotationDeg = 0f;
    private static boolean overlayTextCustomTime = false;
    private static String overlayTextStartStr = "0";
    private static String overlayTextEndStr = "5";
    private static int fillMode = FILL_BLUR;
    private static int audioMode = AUDIO_ORIG;
    private static int origVolumePct = 100;
    private static int customVolumePct = 100;
    private static double speedFactor = 1.0;
    private static int targetRes = 0; // 0=orig, 1080, 720, 480
    private static String savedOutputName = "";


    // Frame-accurate MediaPlayer + TextureView
    private MediaPlayer mediaPlayer;
    private Surface previewSurface;
    private boolean isPlayerPrepared = false;
    private boolean isPlayingPreview = false;
    private int videoNaturalW = 0;
    private int videoNaturalH = 0;
    private long lastScrubSeekMs = 0L;

    private boolean isUpdatingUi = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService filmstripExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean isCancelled = new AtomicBoolean(false);
    private volatile long activeSessionId = -1;
    private volatile int filmstripGenToken = 0;

    private Uri lastResultUri;
    private boolean lastResultIsVideo = true;

    // Views
    private MaterialCardView cardEmpty, cardResult;
    private View layoutWorkspace, layoutFillMode, layoutCustomMp3Box, layoutOrigVolBox, layoutCustomVolBox, layoutProgress;
    private TextView tvOrigVolLabel, tvCustomVolLabel;
    private Slider sliderOrigVolume, sliderCustomVolume;
    private View panelTrim, panelRotate, panelFormat, panelText, panelAudio, panelSpeed, panelReverse, panelQuality, layoutTextTimeBox;
    private ImageView iconToolTrim, iconToolRotate, iconToolFormat, iconToolText, iconToolAudio, iconToolSpeed, iconToolReverse, iconToolQuality;
    private View previewOuterBox, previewCanvasBox;
    private ImageView ivPreviewBlurBg;
    private TextureView texturePreview;
    private CropOverlayView cropOverlayView;
    private VideoTextOverlayView videoTextOverlay;
    private TextInputEditText etVideoOverlayText, etTextStartSec, etTextEndSec;
    private MaterialSwitch switchTextCustomTime;
    private Slider sliderTextSize;
    private MaterialSwitch switchManualCrop;
    private MaterialButton btnResetCrop;
    private VideoFilmstripView videoFilmstrip;
    private ImageButton btnCenterPlayPause;
    private TextView tvActiveClipName, tvTotalTimelineDur, tvVideoPreviewBadge, tvActiveTrimRange, tvVideoZoomLabel;
    private TextView tvVideoStart, tvVideoDuration, tvVideoEnd, tvCustomAudioName, tvStatus, tvResultInfo;
    private ChipGroup chipGroupRotate;
    private MaterialSwitch switchFlipH, switchFlipV, switchClipReverse, switchClipReverseAudio;
    private TextInputEditText etOutputName;
    private MaterialButton btnQuickPlay, btnVideoUndo, btnStartExport, btnExtractMp3, btnCancel;
    private LinearProgressIndicator progressBar;

    private final Runnable previewUpdater = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer != null && isPlayerPrepared && isPlayingPreview) {
                try {
                    AudioUtils.VideoInfo clip = getActiveClip();
                    if (clip == null) {
                        pauseVideoPreview();
                        return;
                    }
                    int pos = mediaPlayer.getCurrentPosition();
                    if (isPlayingReversedFile) {
                        long mappedMs = Math.max(clip.trimStartMs, clip.trimEndMs - pos);
                        videoFilmstrip.setActivePlayhead(activeClipIndex, mappedMs);
                        updateTimeReadout(mappedMs);
                        if (!mediaPlayer.isPlaying()) {
                            pauseVideoPreview();
                        } else {
                            handler.postDelayed(this, 60);
                        }
                    } else {
                        videoFilmstrip.setActivePlayhead(activeClipIndex, pos);
                        updateTimeReadout(pos);
                        if (pos >= clip.trimEndMs || !mediaPlayer.isPlaying()) {
                            pauseVideoPreview();
                        } else {
                            handler.postDelayed(this, 60);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }
    };

    private long reversePlayheadMs = 0L;
    private long lastReverseTickMs = 0L;
    private File reversePreviewFile = null;
    private String reversePreviewKey = null;
    private volatile boolean isGeneratingReversePreview = false;
    private boolean isPlayingReversedFile = false;

    private final Runnable reversePreviewUpdater = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer != null && isPlayerPrepared && isPlayingPreview) {
                AudioUtils.VideoInfo clip = getActiveClip();
                if (clip == null || !clip.reverse) {
                    pauseVideoPreview();
                    return;
                }
                long now = System.currentTimeMillis();
                long dt = Math.max(40L, Math.min(180L, now - lastReverseTickMs));
                lastReverseTickMs = now;
                long step = Math.max(30L, Math.round(dt * speedFactor));
                reversePlayheadMs -= step;

                if (reversePlayheadMs <= clip.trimStartMs) {
                    reversePlayheadMs = clip.trimStartMs;
                    videoFilmstrip.setActivePlayhead(activeClipIndex, reversePlayheadMs);
                    updateTimeReadout(reversePlayheadMs);
                    seekPlayerExact(reversePlayheadMs);
                    pauseVideoPreview();
                } else {
                    videoFilmstrip.setActivePlayhead(activeClipIndex, reversePlayheadMs);
                    updateTimeReadout(reversePlayheadMs);
                    seekPlayerExact(reversePlayheadMs);
                    handler.postDelayed(this, 65);
                }
            }
        }
    };

    private final ActivityResultLauncher<String[]> pickVideosLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> {
                if (uris != null && !uris.isEmpty() && getContext() != null) {
                    pauseVideoPreview();
                    boolean wasEmpty = clips.isEmpty();
                    if (!clips.isEmpty()) pushUndoState();
                    for (Uri uri : uris) {
                        AudioUtils.VideoInfo vi = AudioUtils.getVideoInfo(getContext(), uri);
                        if (vi.durationMs >= 300) {
                            clips.add(vi);
                        }
                    }
                    if (!clips.isEmpty()) {
                        if (wasEmpty) {
                            activeClipIndex = 0;
                            etOutputName.setText(AudioUtils.stripExtension(clips.get(0).displayName) + "_edit");
                        } else {
                            activeClipIndex = clips.size() - 1;
                        }
                        refreshWorkspace();
                    }
                }
            });

    private final ActivityResultLauncher<String[]> pickCustomAudioLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null && getContext() != null) {
                    customAudioUri = uri;
                    customAudioName = AudioUtils.getFileName(getContext(), uri);
                    tvCustomAudioName.setText("Выбран: " + customAudioName);
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_video, container, false);

        cardEmpty = view.findViewById(R.id.cardVideoEmpty);
        layoutWorkspace = view.findViewById(R.id.layoutVideoWorkspace);
        previewOuterBox = view.findViewById(R.id.previewOuterBox);
        previewCanvasBox = view.findViewById(R.id.previewCanvasBox);
        ivPreviewBlurBg = view.findViewById(R.id.ivPreviewBlurBg);
        texturePreview = view.findViewById(R.id.textureVideoPreview);
        texturePreview.setOpaque(false);
        cropOverlayView = view.findViewById(R.id.cropOverlayView);
        videoTextOverlay = view.findViewById(R.id.videoTextOverlay);
        etVideoOverlayText = view.findViewById(R.id.etVideoOverlayText);
        etTextStartSec = view.findViewById(R.id.etTextStartSec);
        etTextEndSec = view.findViewById(R.id.etTextEndSec);
        switchTextCustomTime = view.findViewById(R.id.switchTextCustomTime);
        sliderTextSize = view.findViewById(R.id.sliderTextSize);
        switchManualCrop = view.findViewById(R.id.switchManualCrop);
        btnResetCrop = view.findViewById(R.id.btnResetCrop);
        cropOverlayView.setCropRect(cropLeft, cropTop, cropRight, cropBottom);
        cropOverlayView.setListener((l, t, r, b) -> {
            cropLeft = l;
            cropTop = t;
            cropRight = r;
            cropBottom = b;
        });
        switchManualCrop.setChecked(manualCropEnabled);
        btnResetCrop.setVisibility(manualCropEnabled ? View.VISIBLE : View.GONE);
        switchManualCrop.setOnCheckedChangeListener((btn, checked) -> {
            manualCropEnabled = checked;
            btnResetCrop.setVisibility(checked ? View.VISIBLE : View.GONE);
            applyTextureTransform();
        });
        btnResetCrop.setOnClickListener(v -> cropOverlayView.resetCrop());
        videoFilmstrip = view.findViewById(R.id.videoFilmstrip);
        btnCenterPlayPause = view.findViewById(R.id.btnCenterPlayPause);
        tvActiveClipName = view.findViewById(R.id.tvActiveClipName);
        tvTotalTimelineDur = view.findViewById(R.id.tvTotalTimelineDur);
        tvVideoPreviewBadge = view.findViewById(R.id.tvVideoPreviewBadge);
        tvActiveTrimRange = view.findViewById(R.id.tvActiveTrimRange);
        tvVideoZoomLabel = view.findViewById(R.id.tvVideoZoomLabel);

        panelTrim = view.findViewById(R.id.panelTrim);
        panelRotate = view.findViewById(R.id.panelRotate);
        panelFormat = view.findViewById(R.id.panelFormat);
        panelText = view.findViewById(R.id.panelText);
        layoutTextTimeBox = view.findViewById(R.id.layoutTextTimeBox);
        panelAudio = view.findViewById(R.id.panelAudio);
        panelSpeed = view.findViewById(R.id.panelSpeed);
        panelReverse = view.findViewById(R.id.panelReverse);
        panelQuality = view.findViewById(R.id.panelQuality);

        iconToolTrim = view.findViewById(R.id.iconToolTrim);
        iconToolRotate = view.findViewById(R.id.iconToolRotate);
        iconToolFormat = view.findViewById(R.id.iconToolFormat);
        iconToolText = view.findViewById(R.id.iconToolText);
        iconToolAudio = view.findViewById(R.id.iconToolAudio);
        iconToolSpeed = view.findViewById(R.id.iconToolSpeed);
        iconToolReverse = view.findViewById(R.id.iconToolReverse);
        iconToolQuality = view.findViewById(R.id.iconToolQuality);

        tvVideoStart = view.findViewById(R.id.tvVideoStart);
        tvVideoDuration = view.findViewById(R.id.tvVideoDuration);
        tvVideoEnd = view.findViewById(R.id.tvVideoEnd);
        chipGroupRotate = view.findViewById(R.id.chipGroupVideoRotate);
        switchFlipH = view.findViewById(R.id.switchFlipH);
        switchFlipV = view.findViewById(R.id.switchFlipV);
        switchClipReverse = view.findViewById(R.id.switchClipReverse);
        switchClipReverseAudio = view.findViewById(R.id.switchClipReverseAudio);
        layoutFillMode = view.findViewById(R.id.layoutVideoFillMode);
        layoutCustomMp3Box = view.findViewById(R.id.layoutCustomMp3Box);
        layoutOrigVolBox = view.findViewById(R.id.layoutOrigVolBox);
        layoutCustomVolBox = view.findViewById(R.id.layoutCustomVolBox);
        tvOrigVolLabel = view.findViewById(R.id.tvOrigVolLabel);
        tvCustomVolLabel = view.findViewById(R.id.tvCustomVolLabel);
        sliderOrigVolume = view.findViewById(R.id.sliderOrigVolume);
        sliderCustomVolume = view.findViewById(R.id.sliderCustomVolume);
        tvCustomAudioName = view.findViewById(R.id.tvVideoCustomAudioName);
        etOutputName = view.findViewById(R.id.etVideoOutputName);

        btnQuickPlay = view.findViewById(R.id.btnQuickPlay);
        btnVideoUndo = view.findViewById(R.id.btnVideoUndo);
        view.findViewById(R.id.btnQuickSplit).setOnClickListener(v -> splitActiveClipAtPlayhead());
        btnVideoUndo.setOnClickListener(v -> performUndo());
        btnStartExport = view.findViewById(R.id.btnStartVideoExport);
        btnExtractMp3 = view.findViewById(R.id.btnExtractMp3FromVideo);
        layoutProgress = view.findViewById(R.id.layoutVideoProgress);
        progressBar = view.findViewById(R.id.progressVideo);
        tvStatus = view.findViewById(R.id.tvVideoStatus);
        btnCancel = view.findViewById(R.id.btnCancelVideo);
        cardResult = view.findViewById(R.id.cardVideoResult);
        tvResultInfo = view.findViewById(R.id.tvVideoResultInfo);

        setupTextureView();
        setupFilmstrip();



        // Pickers
        view.findViewById(R.id.btnPickInitialVideos).setOnClickListener(v ->
                pickVideosLauncher.launch(new String[]{"video/*"}));
        view.findViewById(R.id.btnAddMoreVideos).setOnClickListener(v ->
                pickVideosLauncher.launch(new String[]{"video/*"}));

        // Transport
        btnCenterPlayPause.setOnClickListener(v -> toggleVideoPreview());
        btnQuickPlay.setOnClickListener(v -> toggleVideoPreview());
        view.findViewById(R.id.btnPrevClip).setOnClickListener(v -> {
            if (activeClipIndex > 0) {
                pauseVideoPreview();
                activeClipIndex--;
                bindActiveClip();
            }
        });
        view.findViewById(R.id.btnNextClip).setOnClickListener(v -> {
            if (activeClipIndex < clips.size() - 1) {
                pauseVideoPreview();
                activeClipIndex++;
                bindActiveClip();
            }
        });

        // Quick pills
        view.findViewById(R.id.btnQuickMinus1).setOnClickListener(v -> nudgePlayhead(-1000));
        view.findViewById(R.id.btnQuickPlus1).setOnClickListener(v -> nudgePlayhead(1000));
        view.findViewById(R.id.btnQuickEnding).setOnClickListener(v -> playClipEnding());

        // Set start/end here buttons
        view.findViewById(R.id.btnVidSetStartHere).setOnClickListener(v -> {
            AudioUtils.VideoInfo clip = getActiveClip();
            if (clip == null) return;
            long pos = videoFilmstrip.getPlayheadMs();
            if (pos < clip.trimEndMs - 300L) {
                clip.trimStartMs = pos;
                videoFilmstrip.setClips(clips, activeClipIndex, clip.trimStartMs);
                updateTrimLabels();
                updateTotalDurationHeader();
            }
        });
        view.findViewById(R.id.btnVidSetEndHere).setOnClickListener(v -> {
            AudioUtils.VideoInfo clip = getActiveClip();
            if (clip == null) return;
            long pos = videoFilmstrip.getPlayheadMs();
            if (pos > clip.trimStartMs + 300L) {
                clip.trimEndMs = pos;
                videoFilmstrip.setClips(clips, activeClipIndex, clip.trimStartMs);
                updateTrimLabels();
                updateTotalDurationHeader();
            }
        });


        // Delete clip
        view.findViewById(R.id.btnClipRemove).setOnClickListener(v -> {
            if (!clips.isEmpty() && activeClipIndex >= 0 && activeClipIndex < clips.size()) {
                deleteClipAt(activeClipIndex);
            }
        });

        // Circular tool buttons
        view.findViewById(R.id.toolTrim).setOnClickListener(v -> selectTool(0));
        view.findViewById(R.id.toolRotate).setOnClickListener(v -> selectTool(1));
        view.findViewById(R.id.toolFormat).setOnClickListener(v -> selectTool(2));
        view.findViewById(R.id.toolText).setOnClickListener(v -> selectTool(3));
        view.findViewById(R.id.toolAudio).setOnClickListener(v -> selectTool(4));
        view.findViewById(R.id.toolSpeed).setOnClickListener(v -> selectTool(5));
        view.findViewById(R.id.toolReverse).setOnClickListener(v -> selectTool(6));
        view.findViewById(R.id.toolQuality).setOnClickListener(v -> selectTool(7));

        setupTextOverlayControls(view);

        // Rotate / Flip
        chipGroupRotate.setOnCheckedStateChangeListener((g, ids) -> {
            if (isUpdatingUi || ids.isEmpty()) return;
            AudioUtils.VideoInfo clip = getActiveClip();
            if (clip == null) return;
            int id = ids.get(0);
            if (id == R.id.chipRot0) clip.extraRotateDeg = 0;
            else if (id == R.id.chipRot90) clip.extraRotateDeg = 90;
            else if (id == R.id.chipRot180) clip.extraRotateDeg = 180;
            else if (id == R.id.chipRot270) clip.extraRotateDeg = 270;
            applyTextureTransform();
        });
        switchFlipH.setOnCheckedChangeListener((b, checked) -> {
            if (isUpdatingUi) return;
            AudioUtils.VideoInfo clip = getActiveClip();
            if (clip != null) {
                clip.flipH = checked;
                applyTextureTransform();
            }
        });
        switchFlipV.setOnCheckedChangeListener((b, checked) -> {
            if (isUpdatingUi) return;
            AudioUtils.VideoInfo clip = getActiveClip();
            if (clip != null) {
                clip.flipV = checked;
                applyTextureTransform();
            }
        });
        switchClipReverse.setOnCheckedChangeListener((b, checked) -> {
            if (isUpdatingUi) return;
            AudioUtils.VideoInfo clip = getActiveClip();
            if (clip != null) {
                pauseVideoPreview();
                clip.reverse = checked;
                switchClipReverseAudio.setVisibility(checked ? View.VISIBLE : View.GONE);
                videoFilmstrip.invalidate();
                applyTextureTransform();
                if (checked) {
                    prepareReversePreviewAndPlay(clip, false);
                } else {
                    isPlayingReversedFile = false;
                    preparePlayerForClip(clip);
                }
            }
        });
        switchClipReverseAudio.setOnCheckedChangeListener((b, checked) -> {
            if (isUpdatingUi) return;
            AudioUtils.VideoInfo clip = getActiveClip();
            if (clip != null) {
                clip.reverseAudio = checked;
                if (clip.reverse) {
                    pauseVideoPreview();
                    clearReversePreviewCache();
                    prepareReversePreviewAndPlay(clip, false);
                }
            }
        });

        // Format & Fill
        ChipGroup aspectGroup = view.findViewById(R.id.chipGroupVideoAspect);
        aspectGroup.setOnCheckedStateChangeListener((g, ids) -> {
            if (ids.isEmpty()) return;
            int id = ids.get(0);
            if (id == R.id.chipAspectOrig) aspectMode = ASPECT_ORIG;
            else if (id == R.id.chipAspect169) aspectMode = ASPECT_16_9;
            else if (id == R.id.chipAspect916) aspectMode = ASPECT_9_16;
            else if (id == R.id.chipAspect11) aspectMode = ASPECT_1_1;
            else if (id == R.id.chipAspect45) aspectMode = ASPECT_4_5;
            layoutFillMode.setVisibility(aspectMode == ASPECT_ORIG ? View.GONE : View.VISIBLE);
            applyTextureTransform();
        });

        ChipGroup fillGroup = view.findViewById(R.id.chipGroupVideoFill);
        fillGroup.setOnCheckedStateChangeListener((g, ids) -> {
            if (ids.isEmpty()) return;
            int id = ids.get(0);
            if (id == R.id.chipFillBlur) fillMode = FILL_BLUR;
            else if (id == R.id.chipFillCrop) fillMode = FILL_CROP;
            else if (id == R.id.chipFillPad) fillMode = FILL_PAD;
            applyTextureTransform();
        });

        // Audio + Volume sliders
        ChipGroup audioGroup = view.findViewById(R.id.chipGroupVideoAudio);
        audioGroup.setOnCheckedStateChangeListener((g, ids) -> {
            if (ids.isEmpty()) return;
            int id = ids.get(0);
            if (id == R.id.chipVidAudioOrig) audioMode = AUDIO_ORIG;
            else if (id == R.id.chipVidAudioMute) audioMode = AUDIO_MUTE;
            else if (id == R.id.chipVidAudioCustom) audioMode = AUDIO_CUSTOM;
            else if (id == R.id.chipVidAudioMix) audioMode = AUDIO_MIX;
            updateAudioControlsUi();
        });
        sliderOrigVolume.addOnChangeListener((slider, value, fromUser) -> {
            origVolumePct = Math.round(value);
            tvOrigVolLabel.setText("Громкость видео: " + origVolumePct + "%");
            if (mediaPlayer != null && isPlayerPrepared) {
                float v = (audioMode == AUDIO_MUTE || audioMode == AUDIO_CUSTOM) ? 0f : (origVolumePct / 100f);
                try { mediaPlayer.setVolume(v, v); } catch (Exception ignored) {}
            }
        });
        sliderCustomVolume.addOnChangeListener((slider, value, fromUser) -> {
            customVolumePct = Math.round(value);
            tvCustomVolLabel.setText("Громкость своего MP3: " + customVolumePct + "%");
        });
        view.findViewById(R.id.btnPickVideoCustomAudio).setOnClickListener(v ->
                pickCustomAudioLauncher.launch(new String[]{"audio/mpeg", "audio/*"}));
        btnExtractMp3.setOnClickListener(v -> extractMp3FromActiveClip());

        // Speed drum
        DrumPickerView drumSpeed = view.findViewById(R.id.drumVideoSpeed);
        final double[] speeds = new double[]{0.5, 0.75, 1.0, 1.25, 1.5, 2.0};
        drumSpeed.setItems(new String[]{"0.5x", "0.75x", "1x (обычная)", "1.25x", "1.5x", "2x"}, 2);
        drumSpeed.setOnValueChangedListener((idx, label) -> speedFactor = speeds[idx]);

        // Quality drum
        DrumPickerView drumRes = view.findViewById(R.id.drumVideoRes);
        final int[] resolutions = new int[]{0, 1080, 720, 480};
        drumRes.setItems(new String[]{"Исходное", "1080p Full HD", "720p HD", "480p Компакт"}, 0);
        drumRes.setOnValueChangedListener((idx, label) -> targetRes = resolutions[idx]);

        // Export & Cancel & Result
        btnStartExport.setOnClickListener(v -> startUnifiedExport());
        btnCancel.setOnClickListener(v -> {
            isCancelled.set(true);
            btnCancel.setEnabled(false);
            tvStatus.setText("Отмена...");
            if (activeSessionId > 0) FFmpegKit.cancel(activeSessionId);
            else FFmpegKit.cancel();
        });
        view.findViewById(R.id.btnVideoOpenResult).setOnClickListener(v -> {
            if (lastResultUri != null && getContext() != null) {
                if (lastResultIsVideo) AudioUtils.openVideo(getContext(), lastResultUri);
                else AudioUtils.openAudio(getContext(), lastResultUri);
            }
        });
        view.findViewById(R.id.btnVideoShareResult).setOnClickListener(v -> {
            if (lastResultUri != null && getContext() != null) {
                if (lastResultIsVideo) AudioUtils.shareVideo(getContext(), lastResultUri);
                else AudioUtils.shareAudio(getContext(), lastResultUri);
            }
        });

        // Restore retained state after theme switch
        sliderOrigVolume.setValue(origVolumePct);
        tvOrigVolLabel.setText("Громкость видео: " + origVolumePct + "%");
        sliderCustomVolume.setValue(customVolumePct);
        tvCustomVolLabel.setText("Громкость своего MP3: " + customVolumePct + "%");
        if (customAudioName != null) {
            tvCustomAudioName.setText("Выбран: " + customAudioName);
        }
        if (audioMode == AUDIO_MUTE) audioGroup.check(R.id.chipVidAudioMute);
        else if (audioMode == AUDIO_CUSTOM) audioGroup.check(R.id.chipVidAudioCustom);
        else if (audioMode == AUDIO_MIX) audioGroup.check(R.id.chipVidAudioMix);
        else audioGroup.check(R.id.chipVidAudioOrig);
        updateAudioControlsUi();

        if (!savedOutputName.isEmpty()) {
            etOutputName.setText(savedOutputName);
        }
        if (!clips.isEmpty()) {
            if (activeClipIndex >= clips.size()) activeClipIndex = 0;
            refreshWorkspace();
        }

        return view;
    }

    private void updateAudioControlsUi() {
        boolean needCustom = (audioMode == AUDIO_CUSTOM || audioMode == AUDIO_MIX);
        boolean needOrig = (audioMode == AUDIO_ORIG || audioMode == AUDIO_MIX);
        layoutCustomMp3Box.setVisibility(needCustom ? View.VISIBLE : View.GONE);
        layoutOrigVolBox.setVisibility(needOrig ? View.VISIBLE : View.GONE);
        layoutCustomVolBox.setVisibility(needCustom ? View.VISIBLE : View.GONE);
        if (mediaPlayer != null && isPlayerPrepared) {
            float v = needOrig ? (origVolumePct / 100f) : 0f;
            try { mediaPlayer.setVolume(v, v); } catch (Exception ignored) {}
        }
    }

    private void pushUndoState() {
        if (undoStack.size() >= 25) {
            undoStack.removeLast();
        }
        undoStack.push(new UndoState(clips, activeClipIndex));
        updateUndoButton();
    }

    private void updateUndoButton() {
        if (btnVideoUndo != null) {
            btnVideoUndo.setEnabled(!undoStack.isEmpty());
        }
    }

    private void performUndo() {
        if (undoStack.isEmpty()) return;
        pauseVideoPreview();
        UndoState prev = undoStack.pop();
        clips.clear();
        clips.addAll(prev.snapshot);
        activeClipIndex = Math.max(0, Math.min(prev.activeIdx, Math.max(0, clips.size() - 1)));
        refreshWorkspace();
        updateUndoButton();
        Toast.makeText(getContext(), "Действие отменено", Toast.LENGTH_SHORT).show();
    }

    private void deleteClipAt(int pos) {
        if (pos < 0 || pos >= clips.size()) return;
        pauseVideoPreview();
        pushUndoState();
        clips.remove(pos);
        if (activeClipIndex >= clips.size()) {
            activeClipIndex = Math.max(0, clips.size() - 1);
        }
        refreshWorkspace();
        Toast.makeText(getContext(), "Кусок удалён (можно вернуть кнопкой «Назад»)", Toast.LENGTH_SHORT).show();
    }

    private void splitActiveClipAtPlayhead() {
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip == null) return;
        pauseVideoPreview();
        long pos = videoFilmstrip.getPlayheadMs();
        if (pos <= clip.trimStartMs + 150L || pos >= clip.trimEndMs - 150L) {
            Toast.makeText(getContext(), "Нажмите на нужное место внутри ленты кадров, затем «Отрезать»", Toast.LENGTH_SHORT).show();
            return;
        }
        pushUndoState();
        AudioUtils.VideoInfo rightPart = clip.copy();
        rightPart.trimStartMs = pos;
        rightPart.trimEndMs = clip.trimEndMs;
        clip.trimEndMs = pos;

        clips.add(activeClipIndex + 1, rightPart);
        activeClipIndex = activeClipIndex + 1;
        refreshWorkspace();
        Toast.makeText(getContext(), "Отрезано! Смахните ненужный кусок вверх/вниз для удаления", Toast.LENGTH_SHORT).show();
    }

    private void setupTextureView() {
        texturePreview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surface, int width, int height) {
                previewSurface = new Surface(surface);
                AudioUtils.VideoInfo clip = getActiveClip();
                if (clip != null) {
                    preparePlayerForClip(clip);
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surface, int width, int height) {
                applyTextureTransform();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surface) {
                releasePlayer();
                if (previewSurface != null) {
                    previewSurface.release();
                    previewSurface = null;
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surface) {
            }
        });
    }

    private void setupFilmstrip() {
        videoFilmstrip.setListener(new VideoFilmstripView.OnFilmstripListener() {
            @Override
            public void onClipSelected(int clipIndex) {
                if (clipIndex >= 0 && clipIndex < clips.size()) {
                    pauseVideoPreview();
                    activeClipIndex = clipIndex;
                    bindActiveClip();
                }
            }

            @Override
            public void onScrub(int clipIndex, long clipPositionMs, boolean fromUser) {
                if (isPlayingPreview) pauseVideoPreview();
                updateTimeReadout(clipPositionMs);
                seekPlayerThrottled(clipPositionMs);
            }

            @Override
            public void onClipSwipedDelete(int clipIndex) {
                deleteClipAt(clipIndex);
            }

            @Override
            public void onClipMoved(int fromIndex, int toIndex) {
                if (fromIndex >= 0 && fromIndex < clips.size() && toIndex >= 0 && toIndex < clips.size()) {
                    pushUndoState();
                    Collections.swap(clips, fromIndex, toIndex);
                    activeClipIndex = toIndex;
                    tvActiveClipName.setText((activeClipIndex + 1) + ". " + clips.get(activeClipIndex).displayName);
                }
            }

            @Override
            public void onScaleChanged(float secondsPerCm, boolean isFitAll) {
                if (tvVideoZoomLabel != null) {
                    if (isFitAll) {
                        tvVideoZoomLabel.setText("Масштаб: весь");
                    } else {
                        tvVideoZoomLabel.setText(String.format(Locale.US, "Масштаб: %.1f с/см", secondsPerCm));
                    }
                }
            }

            @Override
            public void onTouchFinished() {
                seekPlayerExact(videoFilmstrip.getPlayheadMs());
            }
        });
    }

    private void seekPlayerThrottled(long ms) {
        long now = System.currentTimeMillis();
        if (now - lastScrubSeekMs >= 90) {
            lastScrubSeekMs = now;
            seekPlayerExact(ms);
        }
    }

    private void seekPlayerExact(long ms) {
        if (mediaPlayer != null && isPlayerPrepared) {
            try {
                mediaPlayer.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
            } catch (Exception ignored) {
            }
        }
    }

    private String buildReversePreviewKey(AudioUtils.VideoInfo clip) {
        if (clip == null || clip.uri == null) return "";
        return clip.uri.toString() + "|" + clip.trimStartMs + "|" + clip.trimEndMs + "|" + clip.reverseAudio;
    }

    private void clearReversePreviewCache() {
        isPlayingReversedFile = false;
        reversePreviewKey = null;
        if (reversePreviewFile != null) {
            //noinspection ResultOfMethodCallIgnored
            reversePreviewFile.delete();
            reversePreviewFile = null;
        }
    }

    private void preparePlayerForReversedFile(AudioUtils.VideoInfo clip, File revFile, boolean autoPlay) {
        releasePlayer();
        if (clip == null || revFile == null || !revFile.exists() || previewSurface == null || getContext() == null) return;
        try {
            isPlayingReversedFile = true;
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(revFile.getAbsolutePath());
            mediaPlayer.setSurface(previewSurface);
            mediaPlayer.setOnPreparedListener(mp -> {
                isPlayerPrepared = true;
                videoNaturalW = mp.getVideoWidth();
                videoNaturalH = mp.getVideoHeight();
                boolean needOrig = (audioMode == AUDIO_ORIG || audioMode == AUDIO_MIX);
                float vol = needOrig ? (origVolumePct / 100f) : 0f;
                try { mp.setVolume(vol, vol); } catch (Exception ignored) {}
                applyTextureTransform();
                videoFilmstrip.setActivePlayhead(activeClipIndex, clip.trimEndMs);
                updateTimeReadout(clip.trimEndMs);
                if (autoPlay) {
                    startVideoPlayback();
                } else {
                    seekPlayerExact(0);
                }
            });
            mediaPlayer.setOnCompletionListener(mp -> pauseVideoPreview());
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            isPlayingReversedFile = false;
            preparePlayerForClip(clip);
        }
    }

    private void prepareReversePreviewAndPlay(AudioUtils.VideoInfo clip, boolean autoPlay) {
        if (clip == null || getContext() == null) return;
        final String key = buildReversePreviewKey(clip);
        if (reversePreviewFile != null && reversePreviewFile.exists() && key.equals(reversePreviewKey)) {
            if (!isPlayingReversedFile || !isPlayerPrepared) {
                preparePlayerForReversedFile(clip, reversePreviewFile, autoPlay);
            } else if (autoPlay) {
                startVideoPlayback();
            }
            return;
        }
        if (isGeneratingReversePreview) {
            Toast.makeText(getContext(), "Подготовка предпросмотра реверса...", Toast.LENGTH_SHORT).show();
            return;
        }

        isGeneratingReversePreview = true;
        Toast.makeText(getContext(), "Готовлю предпросмотр реверса со звуком...", Toast.LENGTH_SHORT).show();
        final Context appCtx = requireContext().getApplicationContext();
        final AudioUtils.VideoInfo snap = clip.copy();

        executor.execute(() -> {
            File inTmp = null;
            File outTmp = null;
            try {
                inTmp = AudioUtils.copyUriToCacheWithExt(appCtx, snap.uri, "revprev_in", ".mp4");
                outTmp = new File(appCtx.getCacheDir(), "revprev_out_" + System.currentTimeMillis() + ".mp4");

                List<String> args = new ArrayList<>();
                args.add("-y");
                args.add("-ss");
                args.add(String.format(Locale.US, "%.3f", snap.trimStartMs / 1000.0));
                args.add("-t");
                args.add(String.format(Locale.US, "%.3f", snap.getEffectiveDurationMs() / 1000.0));
                args.add("-i");
                args.add(inTmp.getAbsolutePath());
                args.add("-vf");
                args.add("scale='min(480,iw)':-2,fps=24,reverse,setpts=PTS-STARTPTS");
                if (snap.hasAudio) {
                    if (snap.reverseAudio) {
                        args.add("-af");
                        args.add("areverse,asetpts=PTS-STARTPTS");
                    }
                    args.add("-c:a");
                    args.add("aac");
                    args.add("-b:a");
                    args.add("96k");
                } else {
                    args.add("-an");
                }
                args.add("-c:v");
                args.add("libx264");
                args.add("-preset");
                args.add("ultrafast");
                args.add("-crf");
                args.add("28");
                args.add("-pix_fmt");
                args.add("yuv420p");
                args.add(outTmp.getAbsolutePath());

                var session = FFmpegKit.executeWithArguments(args.toArray(new String[0]));
                //noinspection ResultOfMethodCallIgnored
                inTmp.delete();

                final File readyFile = (ReturnCode.isSuccess(session.getReturnCode()) && outTmp.exists() && outTmp.length() > 0) ? outTmp : null;
                if (readyFile == null && outTmp.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    outTmp.delete();
                }

                runUi(() -> {
                    isGeneratingReversePreview = false;
                    AudioUtils.VideoInfo current = getActiveClip();
                    if (readyFile != null && current != null && current.reverse && key.equals(buildReversePreviewKey(current))) {
                        clearReversePreviewCache();
                        reversePreviewFile = readyFile;
                        reversePreviewKey = key;
                        preparePlayerForReversedFile(current, readyFile, autoPlay);
                    } else {
                        if (readyFile != null) //noinspection ResultOfMethodCallIgnored
                            readyFile.delete();
                        if (autoPlay && current != null && current.reverse) {
                            // Fallback to silent frame-stepping reverse if FFmpeg preview failed
                            startVideoPlayback();
                        }
                    }
                });
            } catch (Exception e) {
                if (inTmp != null) //noinspection ResultOfMethodCallIgnored
                    inTmp.delete();
                if (outTmp != null) //noinspection ResultOfMethodCallIgnored
                    outTmp.delete();
                runUi(() -> {
                    isGeneratingReversePreview = false;
                    if (autoPlay) startVideoPlayback();
                });
            }
        });
    }

    private void preparePlayerForClip(AudioUtils.VideoInfo clip) {
        isPlayingReversedFile = false;
        releasePlayer();
        if (clip == null || previewSurface == null || getContext() == null) return;
        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(requireContext(), clip.uri);
            mediaPlayer.setSurface(previewSurface);
            mediaPlayer.setOnPreparedListener(mp -> {
                isPlayerPrepared = true;
                videoNaturalW = mp.getVideoWidth();
                videoNaturalH = mp.getVideoHeight();
                boolean needOrig = (audioMode == AUDIO_ORIG || audioMode == AUDIO_MIX);
                float vol = needOrig ? (origVolumePct / 100f) : 0f;
                try { mp.setVolume(vol, vol); } catch (Exception ignored) {}
                applyTextureTransform();
                seekPlayerExact(clip.trimStartMs);
                updateTimeReadout(clip.trimStartMs);
            });
            mediaPlayer.setOnCompletionListener(mp -> pauseVideoPreview());
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            releasePlayer();
        }
    }

    private void releasePlayer() {
        isPlayingPreview = false;
        isPlayerPrepared = false;
        handler.removeCallbacks(previewUpdater);
        handler.removeCallbacks(reversePreviewUpdater);
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
                mediaPlayer.release();
            } catch (Exception ignored) {
            }
            mediaPlayer = null;
        }
        if (btnCenterPlayPause != null) btnCenterPlayPause.setImageResource(R.drawable.ic_play);
        if (btnQuickPlay != null) btnQuickPlay.setText("Играть");
    }

    private void applyTextureTransform() {
        if (texturePreview == null || previewOuterBox == null || previewCanvasBox == null) return;
        int outerW = previewOuterBox.getWidth();
        int outerH = previewOuterBox.getHeight();
        AudioUtils.VideoInfo clip = getActiveClip();
        if (outerW <= 0 || outerH <= 0 || videoNaturalW <= 0 || videoNaturalH <= 0 || clip == null) return;

        int rot = clip.extraRotateDeg;
        float vidW = (rot == 90 || rot == 270) ? videoNaturalH : videoNaturalW;
        float vidH = (rot == 90 || rot == 270) ? videoNaturalW : videoNaturalH;

        // 1. Compute target canvas aspect ratio
        float selectedAspect = 0f;
        String aspectLabel = "";
        if (aspectMode == ASPECT_16_9) { selectedAspect = 16f / 9f; aspectLabel = "16:9"; }
        else if (aspectMode == ASPECT_9_16) { selectedAspect = 9f / 16f; aspectLabel = "9:16"; }
        else if (aspectMode == ASPECT_1_1) { selectedAspect = 1f; aspectLabel = "1:1"; }
        else if (aspectMode == ASPECT_4_5) { selectedAspect = 4f / 5f; aspectLabel = "4:5"; }

        // When manual crop is active, show the full video frame so the user can drag the crop box freely
        float targetAspect = (manualCropEnabled || selectedAspect <= 0f)
                ? (vidW / Math.max(1f, vidH))
                : selectedAspect;

        int canvasW, canvasH;
        if (outerW / (float) outerH > targetAspect) {
            canvasH = outerH;
            canvasW = Math.max(1, Math.round(outerH * targetAspect));
        } else {
            canvasW = outerW;
            canvasH = Math.max(1, Math.round(outerW / targetAspect));
        }

        ViewGroup.LayoutParams lp = previewCanvasBox.getLayoutParams();
        if (lp.width != canvasW || lp.height != canvasH) {
            lp.width = canvasW;
            lp.height = canvasH;
            previewCanvasBox.setLayoutParams(lp);
        }

        if (cropOverlayView != null) {
            cropOverlayView.setVisibility(manualCropEnabled ? View.VISIBLE : View.GONE);
            if (manualCropEnabled) {
                cropOverlayView.setLockedAspect(selectedAspect);
            }
        }

        // 2. Show blurred background only for Blur fill mode with custom aspect (when not in manual crop)
        boolean showBlur = (!manualCropEnabled && aspectMode != ASPECT_ORIG && fillMode == FILL_BLUR);
        if (ivPreviewBlurBg != null) {
            ivPreviewBlurBg.setVisibility(showBlur ? View.VISIBLE : View.GONE);
            ivPreviewBlurBg.setRotation(rot);
            ivPreviewBlurBg.setScaleX(clip.flipH ? -1f : 1f);
            ivPreviewBlurBg.setScaleY(clip.flipV ? -1f : 1f);
        }

        // 3. Compute exact Matrix inside canvasW x canvasH
        boolean isCrop = (!manualCropEnabled && aspectMode != ASPECT_ORIG && fillMode == FILL_CROP);
        float scale = isCrop
                ? Math.max(canvasW / vidW, canvasH / vidH)
                : Math.min(canvasW / vidW, canvasH / vidH);

        float scaledW = videoNaturalW * scale;
        float scaledH = videoNaturalH * scale;

        float sx = (scaledW / canvasW) * (clip.flipH ? -1f : 1f);
        float sy = (scaledH / canvasH) * (clip.flipV ? -1f : 1f);

        Matrix matrix = new Matrix();
        float cx = canvasW / 2f;
        float cy = canvasH / 2f;
        matrix.setScale(sx, sy, cx, cy);
        if (rot != 0) {
            matrix.postRotate(rot, cx, cy);
        }
        texturePreview.setTransform(matrix);
        texturePreview.invalidate();

        // 4. Update badge
        StringBuilder b = new StringBuilder();
        if (!aspectLabel.isEmpty()) b.append(aspectLabel);
        if (rot != 0) { if (b.length() > 0) b.append(" • "); b.append(rot).append("°"); }
        if (clip.flipH) { if (b.length() > 0) b.append(" "); b.append("↔"); }
        if (clip.flipV) { if (b.length() > 0) b.append(" "); b.append("↕"); }
        if (clip.reverse) { if (b.length() > 0) b.append(" • "); b.append("◀◀ Реверс"); }
        if (b.length() > 0) {
            tvVideoPreviewBadge.setText(b.toString());
            tvVideoPreviewBadge.setVisibility(View.VISIBLE);
        } else {
            tvVideoPreviewBadge.setVisibility(View.GONE);
        }
    }

    private void loadFilmstripFrames(AudioUtils.VideoInfo clip) {
        if (clip == null || getContext() == null) return;
        final String uriKey = clip.uri.toString();
        if (videoFilmstrip.hasFramesForUri(uriKey)) return;

        final Context appCtx = requireContext().getApplicationContext();
        final Uri uri = clip.uri;
        final long durMs = Math.max(500L, clip.durationMs);

        filmstripExecutor.execute(() -> {
            List<Bitmap> result = new ArrayList<>();
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                mmr.setDataSource(appCtx, uri);
                int count = 12;
                for (int i = 0; i < count; i++) {
                    long timeUs = (durMs * 1000L * i) / count;
                    Bitmap raw = mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (raw != null) {
                        Bitmap scaled = Bitmap.createScaledBitmap(raw, 96, 96, true);
                        if (scaled != raw) raw.recycle();
                        result.add(scaled);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                try {
                    mmr.release();
                } catch (Exception ignored) {
                }
            }
            if (!result.isEmpty()) {
                final Bitmap blurSample = Bitmap.createScaledBitmap(result.get(0), 18, 18, true);
                runUi(() -> {
                    videoFilmstrip.putFramesForUri(uriKey, result);
                    AudioUtils.VideoInfo cur = getActiveClip();
                    if (cur != null && cur.uri.toString().equals(uriKey) && ivPreviewBlurBg != null) {
                        ivPreviewBlurBg.setImageBitmap(blurSample);
                    }
                });
            }
        });
    }

    private void setupTextOverlayControls(View view) {
        videoTextOverlay.setOnTransformChangeListener((nx, ny, sizeFrac, rotDeg) -> {
            overlayTextX = nx;
            overlayTextY = ny;
            overlayTextSizeFrac = sizeFrac;
            overlayTextRotationDeg = rotDeg;
            if (sliderTextSize != null) {
                float sliderVal = Math.max(4f, Math.min(16f, Math.round(sizeFrac * 100f)));
                if (Math.abs(sliderTextSize.getValue() - sliderVal) >= 1f) {
                    sliderTextSize.setValue(sliderVal);
                }
            }
        });

        etVideoOverlayText.setText(overlayText);
        etVideoOverlayText.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                overlayText = s != null ? s.toString() : "";
                updateTextOverlayView();
            }
        });

        view.findViewById(R.id.btnClearVideoText).setOnClickListener(v -> {
            overlayText = "";
            overlayTextRotationDeg = 0f;
            etVideoOverlayText.setText("");
            updateTextOverlayView();
        });

        ChipGroup colorGroup = view.findViewById(R.id.chipGroupTextColor);
        colorGroup.setOnCheckedStateChangeListener((g, ids) -> {
            if (ids.isEmpty()) return;
            int id = ids.get(0);
            if (id == R.id.chipTextWhite) overlayTextColor = Color.WHITE;
            else if (id == R.id.chipTextYellow) overlayTextColor = Color.parseColor("#FACC15");
            else if (id == R.id.chipTextBlack) overlayTextColor = Color.BLACK;
            else if (id == R.id.chipTextRed) overlayTextColor = Color.parseColor("#EF4444");
            else if (id == R.id.chipTextBlue) overlayTextColor = Color.parseColor("#3B82F6");
            else if (id == R.id.chipTextGreen) overlayTextColor = Color.parseColor("#22C55E");
            updateTextOverlayView();
        });

        ChipGroup styleGroup = view.findViewById(R.id.chipGroupTextStyle);
        styleGroup.setOnCheckedStateChangeListener((g, ids) -> {
            if (ids.isEmpty()) return;
            int id = ids.get(0);
            if (id == R.id.chipStyleOutline) overlayTextStyle = VideoTextOverlayView.STYLE_OUTLINE;
            else if (id == R.id.chipStylePill) overlayTextStyle = VideoTextOverlayView.STYLE_PILL;
            else if (id == R.id.chipStylePlain) overlayTextStyle = VideoTextOverlayView.STYLE_PLAIN;
            updateTextOverlayView();
        });

        sliderTextSize.setValue(Math.round(overlayTextSizeFrac * 100f));
        sliderTextSize.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) {
                overlayTextSizeFrac = value / 100f;
                updateTextOverlayView();
            }
        });

        switchTextCustomTime.setChecked(overlayTextCustomTime);
        layoutTextTimeBox.setVisibility(overlayTextCustomTime ? View.VISIBLE : View.GONE);
        switchTextCustomTime.setOnCheckedChangeListener((b, checked) -> {
            overlayTextCustomTime = checked;
            layoutTextTimeBox.setVisibility(checked ? View.VISIBLE : View.GONE);
        });

        etTextStartSec.setText(overlayTextStartStr);
        etTextEndSec.setText(overlayTextEndStr);
        etTextStartSec.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                overlayTextStartStr = s != null ? s.toString().trim() : "0";
            }
        });
        etTextEndSec.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                overlayTextEndStr = s != null ? s.toString().trim() : "5";
            }
        });

        updateTextOverlayView();
    }

    private void updateTextOverlayView() {
        if (videoTextOverlay != null) {
            videoTextOverlay.setOverlayState(
                    overlayText,
                    overlayTextColor,
                    overlayTextStyle,
                    overlayTextSizeFrac,
                    overlayTextX,
                    overlayTextY,
                    overlayTextRotationDeg
            );
        }
    }

    private void selectTool(int idx) {
        panelTrim.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        panelRotate.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        panelFormat.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        panelText.setVisibility(idx == 3 ? View.VISIBLE : View.GONE);
        panelAudio.setVisibility(idx == 4 ? View.VISIBLE : View.GONE);
        panelSpeed.setVisibility(idx == 5 ? View.VISIBLE : View.GONE);
        panelReverse.setVisibility(idx == 6 ? View.VISIBLE : View.GONE);
        panelQuality.setVisibility(idx == 7 ? View.VISIBLE : View.GONE);

        ImageView[] icons = new ImageView[]{iconToolTrim, iconToolRotate, iconToolFormat, iconToolText, iconToolAudio, iconToolSpeed, iconToolReverse, iconToolQuality};
        int primaryColor = ContextCompat.getColor(requireContext(), R.color.primary);
        int onPrimaryColor = ContextCompat.getColor(requireContext(), R.color.on_primary);
        for (int i = 0; i < icons.length; i++) {
            boolean active = (i == idx);
            icons[i].setBackgroundResource(active ? R.drawable.bg_tool_circle_active : R.drawable.bg_tool_circle);
            icons[i].setImageTintList(ColorStateList.valueOf(active ? onPrimaryColor : primaryColor));
        }
    }

    private AudioUtils.VideoInfo getActiveClip() {
        if (clips.isEmpty() || activeClipIndex < 0 || activeClipIndex >= clips.size()) return null;
        return clips.get(activeClipIndex);
    }

    private void refreshWorkspace() {
        boolean empty = clips.isEmpty();
        cardEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        layoutWorkspace.setVisibility(empty ? View.GONE : View.VISIBLE);
        cardResult.setVisibility(View.GONE);
        if (empty) {
            releasePlayer();
            return;
        }

        btnStartExport.setText(clips.size() > 1
                ? ("Сохранить видео (" + clips.size() + " клипов)")
                : "Сохранить видео MP4");
        updateTotalDurationHeader();
        updateUndoButton();
        bindActiveClip();
    }

    private void updateTotalDurationHeader() {
        long total = 0;
        for (AudioUtils.VideoInfo c : clips) total += c.getEffectiveDurationMs();
        tvTotalTimelineDur.setText("Всего: " + AudioUtils.formatTimeMs(total));
    }

    private void bindActiveClip() {
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip == null) return;

        isUpdatingUi = true;
        tvActiveClipName.setText((activeClipIndex + 1) + ". " + clip.displayName);
        videoFilmstrip.setClips(clips, activeClipIndex, clip.trimStartMs);

        if (clip.extraRotateDeg == 90) chipGroupRotate.check(R.id.chipRot90);
        else if (clip.extraRotateDeg == 180) chipGroupRotate.check(R.id.chipRot180);
        else if (clip.extraRotateDeg == 270) chipGroupRotate.check(R.id.chipRot270);
        else chipGroupRotate.check(R.id.chipRot0);

        switchFlipH.setChecked(clip.flipH);
        switchFlipV.setChecked(clip.flipV);
        switchClipReverse.setChecked(clip.reverse);
        switchClipReverseAudio.setChecked(clip.reverseAudio);
        switchClipReverseAudio.setVisibility(clip.reverse ? View.VISIBLE : View.GONE);
        isUpdatingUi = false;

        updateTrimLabels();
        updateTimeReadout(clip.trimStartMs);
        loadFilmstripFrames(clip);

        if (previewSurface != null) {
            preparePlayerForClip(clip);
        }
    }

    private void updateTimeReadout(long currentMs) {
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip == null) return;
        tvActiveTrimRange.setText(
                AudioUtils.formatTimePreciseMs(currentMs) + "  /  " +
                AudioUtils.formatTimePreciseMs(clip.durationMs)
        );
    }

    private void updateTrimLabels() {
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip == null) return;
        tvVideoStart.setText("Начало: " + AudioUtils.formatTimePreciseMs(clip.trimStartMs));
        tvVideoEnd.setText("Конец: " + AudioUtils.formatTimePreciseMs(clip.trimEndMs));
        tvVideoDuration.setText("Длина: " + AudioUtils.formatTimePreciseMs(clip.getEffectiveDurationMs()));
    }

    private void nudgePlayhead(int deltaMs) {
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip == null) return;
        pauseVideoPreview();
        long cur = videoFilmstrip.getPlayheadMs();
        long next = Math.max(clip.trimStartMs, Math.min(clip.trimEndMs, cur + deltaMs));
        videoFilmstrip.setActivePlayhead(activeClipIndex, next);
        updateTimeReadout(next);
        seekPlayerExact(next);
    }

    private void playClipEnding() {
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip == null || mediaPlayer == null || !isPlayerPrepared) return;
        long jump = Math.max(clip.trimStartMs, clip.trimEndMs - 5000L);
        videoFilmstrip.setActivePlayhead(activeClipIndex, jump);
        updateTimeReadout(jump);
        seekPlayerExact(jump);
        startVideoPlayback();
    }

    private void toggleVideoPreview() {
        if (isPlayingPreview) {
            pauseVideoPreview();
            return;
        }
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip == null) return;
        if (clip.reverse) {
            String key = buildReversePreviewKey(clip);
            if (!isPlayingReversedFile || reversePreviewFile == null || !reversePreviewFile.exists() || !key.equals(reversePreviewKey)) {
                prepareReversePreviewAndPlay(clip, true);
                return;
            }
            if (mediaPlayer == null || !isPlayerPrepared) return;
            long cur = videoFilmstrip.getPlayheadMs();
            if (cur <= clip.trimStartMs + 150L || cur > clip.trimEndMs) {
                cur = clip.trimEndMs;
                videoFilmstrip.setActivePlayhead(activeClipIndex, cur);
                updateTimeReadout(cur);
                seekPlayerExact(0);
            } else {
                long revSeek = Math.max(0L, clip.trimEndMs - cur);
                seekPlayerExact(revSeek);
            }
            startVideoPlayback();
            return;
        }
        if (mediaPlayer == null || !isPlayerPrepared) return;
        long cur = videoFilmstrip.getPlayheadMs();
        if (cur < clip.trimStartMs || cur >= clip.trimEndMs - 150L) {
            cur = clip.trimStartMs;
            videoFilmstrip.setActivePlayhead(activeClipIndex, cur);
            updateTimeReadout(cur);
            seekPlayerExact(cur);
        }
        startVideoPlayback();
    }

    private void startVideoPlayback() {
        if (videoFilmstrip != null) videoFilmstrip.exitReorderMode();
        if (mediaPlayer == null || !isPlayerPrepared) return;
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip != null && clip.reverse && !isPlayingReversedFile) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.pause();
            } catch (Exception ignored) {
            }
            isPlayingPreview = true;
            btnCenterPlayPause.setImageResource(R.drawable.ic_pause);
            btnQuickPlay.setText("Пауза");
            reversePlayheadMs = videoFilmstrip.getPlayheadMs();
            if (reversePlayheadMs <= clip.trimStartMs + 150L || reversePlayheadMs > clip.trimEndMs) {
                reversePlayheadMs = clip.trimEndMs;
            }
            lastReverseTickMs = System.currentTimeMillis();
            handler.removeCallbacks(previewUpdater);
            handler.removeCallbacks(reversePreviewUpdater);
            handler.post(reversePreviewUpdater);
            return;
        }
        try {
            mediaPlayer.start();
            isPlayingPreview = true;
            btnCenterPlayPause.setImageResource(R.drawable.ic_pause);
            btnQuickPlay.setText("Пауза");
            handler.removeCallbacks(reversePreviewUpdater);
            handler.removeCallbacks(previewUpdater);
            handler.post(previewUpdater);
        } catch (Exception e) {
            Toast.makeText(getContext(), "Не удалось воспроизвести", Toast.LENGTH_SHORT).show();
        }
    }

    private void pauseVideoPreview() {
        isPlayingPreview = false;
        handler.removeCallbacks(previewUpdater);
        handler.removeCallbacks(reversePreviewUpdater);
        if (mediaPlayer != null && isPlayerPrepared) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.pause();
            } catch (Exception ignored) {
            }
        }
        if (btnCenterPlayPause != null) btnCenterPlayPause.setImageResource(R.drawable.ic_play);
        if (btnQuickPlay != null) btnQuickPlay.setText("Играть");
    }

    private int[] computeTargetSize(int aspect, int resPref, AudioUtils.VideoInfo refClip) {
        int r = (resPref == 0) ? 720 : resPref;
        if (aspect == ASPECT_ORIG && refClip != null && refClip.getDisplayWidth() > 0 && refClip.getDisplayHeight() > 0) {
            int rw = refClip.getDisplayWidth();
            int rh = refClip.getDisplayHeight();
            if (refClip.extraRotateDeg == 90 || refClip.extraRotateDeg == 270) {
                int t = rw; rw = rh; rh = t;
            }
            if (resPref > 0) {
                if (rw >= rh) {
                    int w = Math.round(rw * (resPref / (float) rh)) / 2 * 2;
                    return new int[]{Math.max(2, w), resPref / 2 * 2};
                } else {
                    int h = Math.round(rh * (resPref / (float) rw)) / 2 * 2;
                    return new int[]{resPref / 2 * 2, Math.max(2, h)};
                }
            }
            return new int[]{(rw / 2) * 2, (rh / 2) * 2};
        }
        if (aspect == ASPECT_9_16) {
            if (r == 1080) return new int[]{1080, 1920};
            if (r == 480) return new int[]{480, 854};
            return new int[]{720, 1280};
        } else if (aspect == ASPECT_1_1) {
            if (r == 1080) return new int[]{1080, 1080};
            if (r == 480) return new int[]{480, 480};
            return new int[]{720, 720};
        } else if (aspect == ASPECT_4_5) {
            if (r == 1080) return new int[]{1080, 1350};
            if (r == 480) return new int[]{480, 600};
            return new int[]{720, 900};
        } else {
            if (r == 1080) return new int[]{1920, 1080};
            if (r == 480) return new int[]{854, 480};
            return new int[]{1280, 720};
        }
    }

    private void extractMp3FromActiveClip() {
        AudioUtils.VideoInfo clip = getActiveClip();
        if (clip == null || getContext() == null) return;
        pauseVideoPreview();

        long clipDurMs = clip.getEffectiveDurationMs();
        String baseName = AudioUtils.stripExtension(clip.displayName) + "_audio";
        final Context appCtx = requireContext().getApplicationContext();
        beginTaskUi("Извлечение MP3", "Подготовка видео...");

        executor.execute(() -> {
            File inTemp = null;
            File outTemp = null;
            try {
                inTemp = AudioUtils.copyUriToCacheWithExt(appCtx, clip.uri, "vid_ext", ".mp4");
                if (isCancelled.get()) {
                    //noinspection ResultOfMethodCallIgnored
                    inTemp.delete();
                    finishCancelled(appCtx, "Извлечение отменено");
                    return;
                }
                outTemp = new File(appCtx.getCacheDir(), "vid_ext_" + System.currentTimeMillis() + ".mp3");

                String[] args = new String[]{
                        "-y",
                        "-ss", String.format(Locale.US, "%.2f", clip.trimStartMs / 1000.0),
                        "-t", String.format(Locale.US, "%.2f", clipDurMs / 1000.0),
                        "-i", inTemp.getAbsolutePath(),
                        "-vn",
                        "-c:a", "libmp3lame",
                        "-b:a", "192k",
                        outTemp.getAbsolutePath()
                };

                final File fIn = inTemp;
                final File fOut = outTemp;
                final long[] lastNotif = {0L};

                var session = FFmpegKit.executeWithArgumentsAsync(args,
                        s -> {
                            activeSessionId = -1;
                            AudioProcessingService.stopTask(appCtx);
                            if (isCancelled.get() || ReturnCode.isCancel(s.getReturnCode())) {
                                finishCancelled(appCtx, "Извлечение отменено");
                            } else if (ReturnCode.isSuccess(s.getReturnCode()) && fOut.exists()) {
                                try {
                                    long sz = fOut.length();
                                    AudioUtils.SaveResult res = AudioUtils.saveMp3Output(appCtx, fOut, baseName);
                                    lastResultUri = res.uri;
                                    lastResultIsVideo = false;
                                    runUi(() -> {
                                        finishUiButtons();
                                        cardResult.setVisibility(View.VISIBLE);
                                        tvResultInfo.setText("MP3 извлечён! Сохранено в " + res.displayPath + "\nРазмер: " + AudioUtils.formatSize(sz));
                                    });
                                } catch (Exception e) {
                                    finishError("Ошибка сохранения: " + e.getMessage());
                                }
                            } else {
                                finishError("В клипе нет звука или ошибка FFmpeg");
                            }
                            if (fIn != null) //noinspection ResultOfMethodCallIgnored
                                fIn.delete();
                            if (fOut != null) //noinspection ResultOfMethodCallIgnored
                                fOut.delete();
                        },
                        log -> {},
                        stats -> updateTaskProgress(appCtx, "Извлечение MP3", stats.getTime(), clipDurMs, lastNotif)
                );
                activeSessionId = session.getSessionId();
            } catch (Exception e) {
                activeSessionId = -1;
                AudioProcessingService.stopTask(appCtx);
                if (inTemp != null) //noinspection ResultOfMethodCallIgnored
                    inTemp.delete();
                if (outTemp != null) //noinspection ResultOfMethodCallIgnored
                    outTemp.delete();
                finishError("Ошибка: " + e.getMessage());
            }
        });
    }

    private void startUnifiedExport() {
        if (clips.isEmpty() || getContext() == null) return;
        pauseVideoPreview();

        if ((audioMode == AUDIO_CUSTOM || audioMode == AUDIO_MIX) && customAudioUri == null) {
            Toast.makeText(getContext(), "Выберите MP3 во вкладке «Звук»", Toast.LENGTH_SHORT).show();
            selectTool(4);
            return;
        }

        String outName = etOutputName.getText() != null ? etOutputName.getText().toString().trim() : "";
        if (outName.isEmpty()) outName = AudioUtils.stripExtension(clips.get(0).displayName) + "_edit";

        final String finalOutName = outName;
        final List<AudioUtils.VideoInfo> snapshot = new ArrayList<>(clips);
        final int fAspect = aspectMode;
        final int fFill = fillMode;
        final int fAudio = audioMode;
        final float fOrigVol = origVolumePct / 100f;
        final float fCustomVol = customVolumePct / 100f;
        final double fSpeed = speedFactor;
        final int fRes = targetRes;
        final Uri fCustomAudio = customAudioUri;
        final Context appCtx = requireContext().getApplicationContext();

        long totalRawMs = 0;
        boolean anyHasAudio = false;
        for (AudioUtils.VideoInfo c : snapshot) {
            totalRawMs += c.getEffectiveDurationMs();
            if (c.hasAudio) anyHasAudio = true;
        }
        final long expectedOutMs = Math.round(totalRawMs / fSpeed);
        final boolean includeOrigAudio = ((fAudio == AUDIO_ORIG || fAudio == AUDIO_MIX) && anyHasAudio);

        final boolean fHasManualCrop = manualCropEnabled
                && (cropLeft > 0.005f || cropTop > 0.005f || cropRight < 0.995f || cropBottom < 0.995f);
        final float fCropL = cropLeft;
        final float fCropT = cropTop;
        final float fCropW = Math.max(0.1f, cropRight - cropLeft);
        final float fCropH = Math.max(0.1f, cropBottom - cropTop);

        final String fOverlayText = overlayText != null ? overlayText.trim() : "";
        final boolean fHasText = !fOverlayText.isEmpty();
        final int fTextColor = overlayTextColor;
        final int fTextStyle = overlayTextStyle;
        final float fTextSizeFrac = overlayTextSizeFrac;
        final float fTextX = overlayTextX;
        final float fTextY = overlayTextY;
        final float fTextRot = overlayTextRotationDeg;
        final boolean fTextCustomTime = overlayTextCustomTime;
        double parsedTxtStart = 0.0, parsedTxtEnd = 5.0;
        try { parsedTxtStart = Math.max(0.0, Double.parseDouble(overlayTextStartStr.replace(',', '.'))); } catch (Exception ignored) {}
        try { parsedTxtEnd = Math.max(parsedTxtStart + 0.1, Double.parseDouble(overlayTextEndStr.replace(',', '.'))); } catch (Exception ignored) {}
        final double fTextStartSec = parsedTxtStart;
        final double fTextEndSec = parsedTxtEnd;

        boolean singleFastCopy = (snapshot.size() == 1
                && snapshot.get(0).extraRotateDeg == 0
                && !snapshot.get(0).flipH
                && !snapshot.get(0).flipV
                && !snapshot.get(0).reverse
                && fAspect == ASPECT_ORIG
                && !fHasManualCrop
                && !fHasText
                && fAudio == AUDIO_ORIG
                && origVolumePct == 100
                && Math.abs(fSpeed - 1.0) < 0.01
                && fRes == 0
                && !snapshot.get(0).isTrimmed());

        beginTaskUi("Сохранение видео", "Подготовка (" + snapshot.size() + " клип.)...");

        executor.execute(() -> {
            List<File> tempVids = new ArrayList<>();
            File inAud = null;
            File textPngFile = null;
            File outVid = null;
            try {
                for (int i = 0; i < snapshot.size(); i++) {
                    if (isCancelled.get()) {
                        for (File f : tempVids) //noinspection ResultOfMethodCallIgnored
                            f.delete();
                        finishCancelled(appCtx, "Обработка отменена");
                        return;
                    }
                    tempVids.add(AudioUtils.copyUriToCacheWithExt(appCtx, snapshot.get(i).uri, "vclip_" + i, ".mp4"));
                }
                if ((fAudio == AUDIO_CUSTOM || fAudio == AUDIO_MIX) && fCustomAudio != null) {
                    inAud = AudioUtils.copyUriToCacheWithExt(appCtx, fCustomAudio, "vaud", ".mp3");
                }
                outVid = new File(appCtx.getCacheDir(), "vout_" + System.currentTimeMillis() + ".mp4");

                List<String> args = new ArrayList<>();
                args.add("-y");

                if (singleFastCopy) {
                    args.add("-i");
                    args.add(tempVids.get(0).getAbsolutePath());
                    args.add("-c");
                    args.add("copy");
                    args.add("-movflags");
                    args.add("+faststart");
                    args.add(outVid.getAbsolutePath());
                } else {
                    for (int i = 0; i < snapshot.size(); i++) {
                        AudioUtils.VideoInfo c = snapshot.get(i);
                        args.add("-ss");
                        args.add(String.format(Locale.US, "%.3f", c.trimStartMs / 1000.0));
                        args.add("-t");
                        args.add(String.format(Locale.US, "%.3f", c.getEffectiveDurationMs() / 1000.0));
                        args.add("-i");
                        args.add(tempVids.get(i).getAbsolutePath());
                    }
                    int[] wh = computeTargetSize(fAspect, fRes, snapshot.get(0));
                    int W = wh[0], H = wh[1];
                    if (fHasManualCrop && fAspect == ASPECT_ORIG) {
                        W = Math.max(2, (Math.round(W * fCropW) / 2) * 2);
                        H = Math.max(2, (Math.round(H * fCropH) / 2) * 2);
                    }

                    int nextInputIdx = snapshot.size();
                    int customAudioInputIdx = -1;
                    if ((fAudio == AUDIO_CUSTOM || fAudio == AUDIO_MIX) && inAud != null) {
                        customAudioInputIdx = nextInputIdx++;
                        args.add("-i");
                        args.add(inAud.getAbsolutePath());
                    }

                    int textInputIdx = -1;
                    if (fHasText) {
                        textPngFile = new File(appCtx.getCacheDir(), "vtxt_" + System.currentTimeMillis() + ".png");
                        Bitmap txtBmp = VideoTextOverlayView.renderToBitmap(
                                W, H, fOverlayText, fTextColor, fTextStyle, fTextSizeFrac, fTextX, fTextY, fTextRot
                        );
                        try (FileOutputStream fos = new FileOutputStream(textPngFile)) {
                            txtBmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                        } finally {
                            txtBmp.recycle();
                        }
                        textInputIdx = nextInputIdx++;
                        args.add("-i");
                        args.add(textPngFile.getAbsolutePath());
                    }

                    StringBuilder fc = new StringBuilder();
                    StringBuilder concatIn = new StringBuilder();

                    for (int i = 0; i < snapshot.size(); i++) {
                        AudioUtils.VideoInfo c = snapshot.get(i);
                        List<String> baseV = new ArrayList<>();
                        if (c.extraRotateDeg == 90) baseV.add("transpose=1");
                        else if (c.extraRotateDeg == 180) {
                            baseV.add("transpose=1");
                            baseV.add("transpose=1");
                        } else if (c.extraRotateDeg == 270) baseV.add("transpose=2");
                        if (c.flipH) baseV.add("hflip");
                        if (c.flipV) baseV.add("vflip");
                        if (fHasManualCrop) {
                            baseV.add(String.format(
                                    Locale.US,
                                    "crop=max(2\\,trunc(iw*%.4f/2)*2):max(2\\,trunc(ih*%.4f/2)*2):trunc(iw*%.4f):trunc(ih*%.4f)",
                                    fCropW, fCropH, fCropL, fCropT
                            ));
                        }
                        if (Math.abs(fSpeed - 1.0) > 0.01) {
                            baseV.add(String.format(Locale.US, "setpts=%.4f*PTS", 1.0 / fSpeed));
                        }
                        String prefix = baseV.isEmpty() ? ("[" + i + ":v]") : ("[" + i + ":v]" + String.join(",", baseV) + ",");

                        String revV = c.reverse ? ",reverse,setpts=PTS-STARTPTS" : "";
                        if (fFill == FILL_BLUR && fAspect != ASPECT_ORIG) {
                            fc.append(prefix)
                              .append("split=2[bg").append(i).append("][fg").append(i).append("];")
                              .append("[bg").append(i).append("]scale=").append(W).append(":").append(H)
                              .append(":force_original_aspect_ratio=increase,crop=").append(W).append(":").append(H)
                              .append(",boxblur=20:5[bgb").append(i).append("];")
                              .append("[fg").append(i).append("]scale=").append(W).append(":").append(H)
                              .append(":force_original_aspect_ratio=decrease[fgf").append(i).append("];")
                              .append("[bgb").append(i).append("][fgf").append(i).append("]overlay=(W-w)/2:(H-h)/2,setsar=1,fps=30,format=yuv420p").append(revV).append("[v").append(i).append("];");
                        } else if (fFill == FILL_CROP && fAspect != ASPECT_ORIG) {
                            fc.append(prefix)
                              .append("scale=").append(W).append(":").append(H)
                              .append(":force_original_aspect_ratio=increase,crop=").append(W).append(":").append(H)
                              .append(",setsar=1,fps=30,format=yuv420p").append(revV).append("[v").append(i).append("];");
                        } else {
                            fc.append(prefix)
                              .append("scale=").append(W).append(":").append(H)
                              .append(":force_original_aspect_ratio=decrease,pad=").append(W).append(":").append(H)
                              .append(":(ow-iw)/2:(oh-ih)/2:black,setsar=1,fps=30,format=yuv420p").append(revV).append("[v").append(i).append("];");
                        }

                        if (includeOrigAudio) {
                            if (c.hasAudio) {
                                fc.append("[").append(i).append(":a]");
                                if (Math.abs(fSpeed - 1.0) > 0.01) {
                                    fc.append("atempo=").append(String.format(Locale.US, "%.2f", fSpeed)).append(",");
                                }
                                fc.append("aformat=sample_rates=44100:channel_layouts=stereo");
                                if (c.reverse && c.reverseAudio) {
                                    fc.append(",areverse,asetpts=PTS-STARTPTS");
                                }
                                fc.append("[a").append(i).append("];");
                            } else {
                                double dSec = Math.max(0.3, (c.getEffectiveDurationMs() / 1000.0) / fSpeed);
                                fc.append("anullsrc=r=44100:cl=stereo,atrim=0:")
                                  .append(String.format(Locale.US, "%.2f", dSec))
                                  .append(",asetpts=PTS-STARTPTS[a").append(i).append("];");
                            }
                            concatIn.append("[v").append(i).append("][a").append(i).append("]");
                        } else {
                            concatIn.append("[v").append(i).append("]");
                        }
                    }

                    String vOutBase = (textInputIdx >= 0) ? "[vbase]" : "[vout]";
                    if (snapshot.size() == 1) {
                        fc.append("[v0]null").append(vOutBase);
                        if (includeOrigAudio) fc.append(";[a0]anull[aout]");
                    } else {
                        if (includeOrigAudio) {
                            fc.append(concatIn).append("concat=n=").append(snapshot.size()).append(":v=1:a=1").append(vOutBase).append("[aout]");
                        } else {
                            fc.append(concatIn).append("concat=n=").append(snapshot.size()).append(":v=1:a=0").append(vOutBase);
                        }
                    }

                    if (textInputIdx >= 0) {
                        fc.append(";[vbase][").append(textInputIdx).append(":v]overlay=0:0");
                        if (fTextCustomTime) {
                            fc.append(String.format(Locale.US, ":enable='between(t,%.2f,%.2f)'", fTextStartSec, fTextEndSec));
                        }
                        fc.append(":format=auto,format=yuv420p[vout]");
                    }

                    String finalAudioLabel = null;
                    if (fAudio == AUDIO_MIX && customAudioInputIdx >= 0 && includeOrigAudio) {
                        fc.append(";[aout]volume=").append(String.format(Locale.US, "%.2f", fOrigVol)).append("[aorig_v];")
                          .append("[").append(customAudioInputIdx).append(":a:0]volume=").append(String.format(Locale.US, "%.2f", fCustomVol))
                          .append(",aformat=sample_rates=44100:channel_layouts=stereo[acust_v];")
                          .append("[aorig_v][acust_v]amix=inputs=2:duration=first:dropout_transition=2[afinal]");
                        finalAudioLabel = "[afinal]";
                    } else if (customAudioInputIdx >= 0) {
                        fc.append(";[").append(customAudioInputIdx).append(":a:0]volume=").append(String.format(Locale.US, "%.2f", fCustomVol))
                          .append("[afinal]");
                        finalAudioLabel = "[afinal]";
                    } else if (includeOrigAudio) {
                        fc.append(";[aout]volume=").append(String.format(Locale.US, "%.2f", fOrigVol)).append("[afinal]");
                        finalAudioLabel = "[afinal]";
                    }

                    args.add("-filter_complex");
                    args.add(fc.toString());
                    args.add("-map");
                    args.add("[vout]");

                    if (finalAudioLabel != null) {
                        args.add("-map");
                        args.add(finalAudioLabel);
                        args.add("-c:a");
                        args.add("aac");
                        args.add("-b:a");
                        args.add("128k");
                        if (customAudioInputIdx >= 0 && fAudio == AUDIO_CUSTOM) {
                            args.add("-shortest");
                        }
                    } else {
                        args.add("-an");
                    }

                    args.add("-c:v");
                    args.add("libx264");
                    args.add("-preset");
                    args.add("ultrafast");
                    args.add("-crf");
                    args.add("23");
                    args.add("-movflags");
                    args.add("+faststart");
                    args.add(outVid.getAbsolutePath());
                }

                final File fInAud = inAud;
                final File fTextPng = textPngFile;
                final File fOutVid = outVid;
                final long[] lastNotif = {0L};

                runUi(() -> {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(0);
                    tvStatus.setText("Сохранение видео: 0%");
                });

                var session = FFmpegKit.executeWithArgumentsAsync(args.toArray(new String[0]),
                        s -> {
                            activeSessionId = -1;
                            AudioProcessingService.stopTask(appCtx);
                            if (isCancelled.get() || ReturnCode.isCancel(s.getReturnCode())) {
                                finishCancelled(appCtx, "Сохранение видео отменено");
                            } else if (ReturnCode.isSuccess(s.getReturnCode()) && fOutVid.exists() && fOutVid.length() > 0) {
                                try {
                                    long sz = fOutVid.length();
                                    AudioUtils.SaveResult res = AudioUtils.saveMp4Output(appCtx, fOutVid, finalOutName);
                                    lastResultUri = res.uri;
                                    lastResultIsVideo = true;
                                    runUi(() -> {
                                        finishUiButtons();
                                        cardResult.setVisibility(View.VISIBLE);
                                        tvResultInfo.setText(
                                                "Готово! Сохранено в " + res.displayPath + "\n" +
                                                "Размер: " + AudioUtils.formatSize(sz)
                                        );
                                    });
                                } catch (Exception e) {
                                    finishError("Ошибка сохранения: " + e.getMessage());
                                }
                            } else {
                                finishError("Ошибка FFmpeg при обработке видео");
                            }
                            for (File f : tempVids) //noinspection ResultOfMethodCallIgnored
                                f.delete();
                            if (fInAud != null) //noinspection ResultOfMethodCallIgnored
                                fInAud.delete();
                            if (fTextPng != null) //noinspection ResultOfMethodCallIgnored
                                fTextPng.delete();
                            if (fOutVid != null) //noinspection ResultOfMethodCallIgnored
                                fOutVid.delete();
                        },
                        log -> {},
                        stats -> updateTaskProgress(appCtx, "Сохранение видео", stats.getTime(), expectedOutMs, lastNotif)
                );
                activeSessionId = session.getSessionId();
            } catch (Exception e) {
                activeSessionId = -1;
                AudioProcessingService.stopTask(appCtx);
                for (File f : tempVids) //noinspection ResultOfMethodCallIgnored
                    f.delete();
                if (inAud != null) //noinspection ResultOfMethodCallIgnored
                    inAud.delete();
                if (textPngFile != null) //noinspection ResultOfMethodCallIgnored
                    textPngFile.delete();
                if (outVid != null) //noinspection ResultOfMethodCallIgnored
                    outVid.delete();
                finishError("Ошибка подготовки: " + e.getMessage());
            }
        });
    }

    private void beginTaskUi(String notifTitle, String status) {
        isCancelled.set(false);
        activeSessionId = -1;
        btnStartExport.setEnabled(false);
        btnExtractMp3.setEnabled(false);
        btnCancel.setEnabled(true);
        cardResult.setVisibility(View.GONE);
        layoutProgress.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        tvStatus.setText(status);
        if (getContext() != null) {
            AudioProcessingService.startTask(getContext().getApplicationContext(), notifTitle, status);
        }
    }

    private void updateTaskProgress(Context appCtx, String title, double timeMs, long expectedMs, long[] lastNotif) {
        if (expectedMs > 0 && !isCancelled.get()) {
            int pct = (int) Math.min(99, Math.round((timeMs / expectedMs) * 100.0));
            String st = title + ": " + pct + "%";
            runUi(() -> {
                progressBar.setIndeterminate(false);
                progressBar.setProgress(pct);
                tvStatus.setText(st);
            });
            long now = System.currentTimeMillis();
            if (now - lastNotif[0] > 500) {
                lastNotif[0] = now;
                AudioProcessingService.updateProgress(appCtx, title, st, pct, false);
            }
        }
    }

    private void finishUiButtons() {
        layoutProgress.setVisibility(View.GONE);
        btnStartExport.setEnabled(!clips.isEmpty());
        btnExtractMp3.setEnabled(!clips.isEmpty());
        btnCancel.setEnabled(true);
    }

    private void finishCancelled(Context appCtx, String msg) {
        AudioProcessingService.stopTask(appCtx);
        runUi(() -> {
            finishUiButtons();
            Toast.makeText(getContext(), msg, Toast.LENGTH_SHORT).show();
        });
    }

    private void finishError(String msg) {
        runUi(() -> {
            finishUiButtons();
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
        pauseVideoPreview();
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) pauseVideoPreview();
    }

    @Override
    public void onDestroyView() {
        if (etOutputName != null && etOutputName.getText() != null) savedOutputName = etOutputName.getText().toString();
        releasePlayer();
        super.onDestroyView();
    }
}