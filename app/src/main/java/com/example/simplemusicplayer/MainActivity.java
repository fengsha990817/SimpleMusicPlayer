package com.example.simplemusicplayer;

import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private Button initReleaseButton;
    private Button playPauseButton;
    private Button stopButton;
    private Button nextButton;
    private Button previousButton;
    private TextView trackTitleView;

    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private MediaSession mediaSession;
    private MediaPlayer mediaPlayer;
    private Handler handler;
    private Runnable progressUpdater;

    private final int[] tracks = {R.raw.music1, R.raw.music2};
    private String[] trackTitles = new String[tracks.length];
    private int currentIndex = 0;

    private boolean initialized = false;
    private boolean hasAudioFocus = false;
    private boolean playWhenFocusGranted = false;
    private boolean playAfterPrepare = false;
    private boolean wasPlayingBeforeLoss = false;
    private boolean isPrepared = false;

    private AudioAttributes playbackAttributes;

    private final AudioManager.OnAudioFocusChangeListener focusChangeListener = focusChange -> {
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_GAIN:
                hasAudioFocus = true;
                if (mediaPlayer != null) {
                    mediaPlayer.setVolume(1f, 1f);
                }
                if (playWhenFocusGranted || wasPlayingBeforeLoss || playAfterPrepare) {
                    startPlaybackIfReady();
                }
                playWhenFocusGranted = false;
                wasPlayingBeforeLoss = false;
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
                hasAudioFocus = false;
                playWhenFocusGranted = false;
                playAfterPrepare = false;
                stopPlaybackInternal(true);
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                wasPlayingBeforeLoss = mediaPlayer != null && mediaPlayer.isPlaying();
                pausePlaybackInternal(false);
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                if (mediaPlayer != null && isPrepared) {
                    mediaPlayer.setVolume(0.2f, 0.2f);
                }
                break;
            default:
                break;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        handler = new Handler(Looper.getMainLooper());
        playbackAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();

        bindViews();
        updateButtonStates(false);
        updatePlayPauseText();
    }

    private void bindViews() {
        trackTitleView = findViewById(R.id.trackTitle);
        initReleaseButton = findViewById(R.id.initReleaseButton);
        playPauseButton = findViewById(R.id.playPauseButton);
        stopButton = findViewById(R.id.stopButton);
        nextButton = findViewById(R.id.nextButton);
        previousButton = findViewById(R.id.previousButton);

        initReleaseButton.setOnClickListener(v -> {
            if (initialized) {
                releasePlayer();
            } else {
                initializePlayer();
            }
        });

        playPauseButton.setOnClickListener(v -> {
            if (!initialized) {
                Toast.makeText(this, R.string.player_not_initialized, Toast.LENGTH_SHORT).show();
                return;
            }
            if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                pausePlaybackInternal(true);
            } else {
                playAfterPrepare = true;
                requestFocusAndPlay();
            }
        });

        stopButton.setOnClickListener(v -> {
            if (!initialized) {
                Toast.makeText(this, R.string.player_not_initialized, Toast.LENGTH_SHORT).show();
                return;
            }
            playAfterPrepare = false;
            stopPlaybackInternal(false);
        });

        nextButton.setOnClickListener(v -> {
            if (!initialized) {
                Toast.makeText(this, R.string.player_not_initialized, Toast.LENGTH_SHORT).show();
                return;
            }
            skipToNext();
        });

        previousButton.setOnClickListener(v -> {
            if (!initialized) {
                Toast.makeText(this, R.string.player_not_initialized, Toast.LENGTH_SHORT).show();
                return;
            }
            skipToPrevious();
        });
    }

    private void initializePlayer() {
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(focusChangeListener, handler)
                .build();

        mediaSession = new MediaSession(this, "SimpleMusicPlayerSession");
        mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                playAfterPrepare = true;
                requestFocusAndPlay();
            }

            @Override
            public void onPause() {
                pausePlaybackInternal(true);
            }

            @Override
            public void onStop() {
                stopPlaybackInternal(false);
            }

            @Override
            public void onSkipToNext() {
                skipToNext();
            }

            @Override
            public void onSkipToPrevious() {
                skipToPrevious();
            }

            @Override
            public void onSeekTo(long pos) {
                if (mediaPlayer != null && isPrepared) {
                    mediaPlayer.seekTo((int) pos);
                    updatePlaybackState(mediaPlayer.isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
                }
            }
        });
        mediaSession.setActive(true);

        loadTrackTitles();
        prepareTrack(currentIndex);
        initialized = true;
        updateButtonStates(true);
        updateTrackTitle();
        initReleaseButton.setText(R.string.release_player);
    }

    private void loadTrackTitles() {
        for (int i = 0; i < tracks.length; i++) {
            trackTitles[i] = readTitleFromFile(tracks[i]);
        }
    }

    private String readTitleFromFile(int resId) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        String title = null;
        try (AssetFileDescriptor afd = getResources().openRawResourceFd(resId)) {
            retriever.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
        } catch (IOException e) {
            title = null;
        } finally {
            retriever.release();
        }
        if (title == null || title.isEmpty()) {
            title = String.format(Locale.getDefault(), "music%d", resId == R.raw.music1 ? 1 : 2);
        }
        return title;
    }

    private void requestFocusAndPlay() {
        if (audioManager == null) {
            return;
        }
        int result = audioManager.requestAudioFocus(audioFocusRequest);
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            hasAudioFocus = true;
            startPlaybackIfReady();
        } else if (result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED) {
            hasAudioFocus = false;
            playWhenFocusGranted = true;
            Toast.makeText(this, R.string.waiting_focus, Toast.LENGTH_SHORT).show();
            updatePlaybackState(PlaybackState.STATE_PAUSED);
        } else {
            hasAudioFocus = false;
            playAfterPrepare = false;
            Toast.makeText(this, R.string.focus_denied, Toast.LENGTH_SHORT).show();
            updatePlaybackState(PlaybackState.STATE_PAUSED);
        }
    }

    private void prepareTrack(int index) {
        releaseMediaPlayer();
        isPrepared = false;
        mediaPlayer = new MediaPlayer();
        mediaPlayer.setAudioAttributes(playbackAttributes);
        try (AssetFileDescriptor afd = getResources().openRawResourceFd(tracks[index])) {
            mediaPlayer.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
        } catch (IOException e) {
            Toast.makeText(this, "无法加载音频资源", Toast.LENGTH_SHORT).show();
            return;
        }

        mediaPlayer.setOnPreparedListener(mp -> {
            isPrepared = true;
            updateMetadata(index);
            updateTrackTitle();
            updatePlaybackState(PlaybackState.STATE_PAUSED);
            if (playAfterPrepare && (hasAudioFocus || playWhenFocusGranted)) {
                startPlaybackIfReady();
            }
        });
        mediaPlayer.setOnCompletionListener(mp -> skipToNext());
        mediaPlayer.prepareAsync();
    }

    private void startPlaybackIfReady() {
        if (mediaPlayer != null && isPrepared && hasAudioFocus) {
            mediaPlayer.setVolume(1f, 1f);
            mediaPlayer.start();
            updatePlaybackState(PlaybackState.STATE_PLAYING);
            updatePlayPauseText();
            scheduleProgressUpdates();
        }
    }

    private void pausePlaybackInternal(boolean fromUser) {
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
        }
        stopProgressUpdates();
        updatePlaybackState(PlaybackState.STATE_PAUSED);
        updatePlayPauseText();
        if (fromUser) {
            playAfterPrepare = false;
        }
    }

    private void stopPlaybackInternal(boolean fromFocus) {
        if (mediaPlayer != null) {
            try {
                mediaPlayer.stop();
            } catch (IllegalStateException ignored) {
            }
        }
        stopProgressUpdates();
        isPrepared = false;
        updatePlaybackState(PlaybackState.STATE_STOPPED);
        updatePlayPauseText();
        if (!fromFocus) {
            abandonAudioFocus();
        }
        prepareTrack(currentIndex);
    }

    private void skipToNext() {
        currentIndex = (currentIndex + 1) % tracks.length;
        playAfterPrepare = mediaPlayer != null && mediaPlayer.isPlaying();
        prepareTrack(currentIndex);
        if (playAfterPrepare) {
            requestFocusAndPlay();
        }
    }

    private void skipToPrevious() {
        currentIndex = (currentIndex - 1 + tracks.length) % tracks.length;
        playAfterPrepare = mediaPlayer != null && mediaPlayer.isPlaying();
        prepareTrack(currentIndex);
        if (playAfterPrepare) {
            requestFocusAndPlay();
        }
    }

    private void updateMetadata(int index) {
        if (mediaSession == null) {
            return;
        }
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        long duration = 0;
        try (AssetFileDescriptor afd = getResources().openRawResourceFd(tracks[index])) {
            retriever.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            String durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (durationStr != null) {
                duration = Long.parseLong(durationStr);
            }
        } catch (IOException ignored) {
        } finally {
            retriever.release();
        }

        android.media.MediaMetadata metadata = new android.media.MediaMetadata.Builder()
                .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, trackTitles[index])
                .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, duration)
                .build();
        mediaSession.setMetadata(metadata);
    }

    private void updatePlaybackState(int state) {
        if (mediaSession == null) {
            return;
        }
        long position = mediaPlayer != null && isPrepared ? mediaPlayer.getCurrentPosition() : 0;
        float playbackSpeed = state == PlaybackState.STATE_PLAYING ? 1f : 0f;
        PlaybackState.Builder builder = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(state, position, playbackSpeed);
        mediaSession.setPlaybackState(builder.build());
    }

    private void scheduleProgressUpdates() {
        stopProgressUpdates();
        progressUpdater = new Runnable() {
            @Override
            public void run() {
                updatePlaybackState(mediaPlayer != null && mediaPlayer.isPlaying()
                        ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
                if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                    handler.postDelayed(this, 1000);
                }
            }
        };
        handler.post(progressUpdater);
    }

    private void stopProgressUpdates() {
        if (progressUpdater != null) {
            handler.removeCallbacks(progressUpdater);
            progressUpdater = null;
        }
    }

    private void updateButtonStates(boolean enabled) {
        playPauseButton.setEnabled(enabled);
        stopButton.setEnabled(enabled);
        nextButton.setEnabled(enabled);
        previousButton.setEnabled(enabled);
    }

    private void updatePlayPauseText() {
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            playPauseButton.setText(R.string.pause);
        } else {
            playPauseButton.setText(R.string.play);
        }
    }

    private void updateTrackTitle() {
        String title = trackTitles[currentIndex];
        trackTitleView.setText(getString(R.string.current_track, title));
    }

    private void abandonAudioFocus() {
        if (audioManager != null && audioFocusRequest != null) {
            audioManager.abandonAudioFocusRequest(audioFocusRequest);
        }
        hasAudioFocus = false;
        playWhenFocusGranted = false;
    }

    private void releaseMediaPlayer() {
        if (mediaPlayer != null) {
            mediaPlayer.reset();
            mediaPlayer.release();
            mediaPlayer = null;
        }
        stopProgressUpdates();
        isPrepared = false;
    }

    private void releasePlayer() {
        releaseMediaPlayer();
        abandonAudioFocus();
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }
        initialized = false;
        updateButtonStates(false);
        initReleaseButton.setText(R.string.init_player);
        updatePlayPauseText();
        trackTitleView.setText("");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releasePlayer();
    }
}
