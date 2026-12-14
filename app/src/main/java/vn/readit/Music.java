package vn.readit;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/** Optional background music with playlist, loop, volume, fade and ducking under narration. */
final class Music {
    private static final float DUCK = 0.22f;
    private static final int STEP_MS = 40;

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Uri> playlist = new ArrayList<>();
    private MediaPlayer player;
    private int index;
    private float volume = 0.25f;
    private float duckedTarget;
    private float currentGain;
    private boolean ducked, loop = true, wanted, closed;
    private Runnable fade;

    Music(Context context) {
        this.context = context.getApplicationContext();
    }

    void setPlaylist(List<String> uris) {
        handler.post(() -> {
            playlist.clear();
            for (String value : uris) {
                if (value == null || value.isEmpty()) continue;
                try {
                    playlist.add(Uri.parse(value));
                } catch (RuntimeException ignored) {
                    // A revoked document grant is silently dropped.
                }
            }
            if (player != null && !playlist.isEmpty() && index >= playlist.size()) index = 0;
        });
    }

    void setLoop(boolean loop) {
        handler.post(() -> this.loop = loop);
    }

    void setVolume(float value) {
        handler.post(() -> {
            volume = Math.max(0f, Math.min(1f, value));
            if (wanted) fadeTo(target());
        });
    }

    void setDucked(boolean value) {
        handler.post(() -> {
            ducked = value;
            if (wanted) fadeTo(target());
        });
    }

    void play() {
        handler.post(() -> {
            wanted = true;
            if (playlist.isEmpty()) return;
            if (player == null) {
                startTrack(index);
            } else if (!player.isPlaying()) {
                player.start();
                fadeTo(target());
            }
        });
    }

    void pause() {
        handler.post(() -> {
            wanted = false;
            if (fade != null) handler.removeCallbacks(fade);
            if (player != null) {
                fadeTo(0f, () -> {
                    if (player != null && !wanted) player.pause();
                });
            }
        });
    }

    void stop() {
        handler.post(() -> {
            wanted = false;
            release();
        });
    }

    private float target() {
        return volume * (ducked ? DUCK : 1f);
    }

    private void startTrack(int position) {
        release();
        if (playlist.isEmpty()) return;
        if (position < 0 || position >= playlist.size()) position = 0;
        index = position;
        MediaPlayer created = new MediaPlayer();
        created.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        created.setOnCompletionListener(mp -> {
            if (closed) return;
            if (loop || index + 1 < playlist.size()) {
                int next = index + 1 < playlist.size() ? index + 1 : 0;
                if (wanted) startTrack(next);
            } else {
                wanted = false;
            }
        });
        created.setOnErrorListener((mp, what, extra) -> {
            if (wanted && index + 1 < playlist.size()) startTrack(index + 1);
            else wanted = false;
            return true;
        });
        try {
            created.setDataSource(context, playlist.get(index));
            created.prepare();
        } catch (Exception e) {
            created.release();
            player = null;
            if (wanted && index + 1 < playlist.size()) startTrack(index + 1);
            return;
        }
        player = created;
        currentGain = 0f;
        player.setVolume(0f, 0f);
        player.start();
        fadeTo(target());
    }

    private void fadeTo(float target) {
        fadeTo(target, null);
    }

    private void fadeTo(float target, Runnable done) {
        if (fade != null) handler.removeCallbacks(fade);
        duckedTarget = target;
        fade = new Runnable() {
            @Override public void run() {
                if (player == null) return;
                if (Math.abs(currentGain - duckedTarget) < 0.02f) {
                    currentGain = duckedTarget;
                    player.setVolume(currentGain, currentGain);
                    if (done != null) done.run();
                    return;
                }
                float delta = duckedTarget > currentGain ? 0.05f : -0.05f;
                currentGain = Math.max(0f, Math.min(1f, currentGain + delta));
                player.setVolume(currentGain, currentGain);
                handler.postDelayed(this, STEP_MS);
            }
        };
        handler.post(fade);
    }

    private void release() {
        if (player != null) {
            try {
                player.stop();
            } catch (IllegalStateException ignored) {
                // Already stopped.
            }
            player.release();
            player = null;
        }
        currentGain = 0f;
    }

    void close() {
        closed = true;
        handler.post(() -> {
            if (fade != null) handler.removeCallbacks(fade);
            release();
        });
    }
}
