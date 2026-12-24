package vn.readit;

import static vn.readit.Strings.tr;

import android.net.Uri;

/** Bundled music and its attribution; resource names form the persisted playlist URIs. */
final class BuiltinMusic {
    static final class Track {
        final String resource, title, artist, license, url;

        Track(String resource, String title, String artist, String license, String url) {
            this.resource = resource;
            this.title = title;
            this.artist = artist;
            this.license = license;
            this.url = url;
        }

        String uri() { return "android.resource://vn.readit/raw/" + resource; }
    }

    private static final String BASE = "https://freemusicarchive.org/music/holiznacc0/public-domain-lofi/";
    static final Track[] TRACKS = {
        new Track("music_calm_currents", "Calm Currents", "HoliznaCC0", "CC0 1.0", BASE + "calm-currents-lofi-relax-calm/"),
        new Track("music_tokyo_sunset", "Tokyo Sunset", "HoliznaCC0", "CC0 1.0", BASE + "tokyo-sunset-lofi-peaceful-soft/"),
        new Track("music_peaceful_drift", "Peaceful Drift", "HoliznaCC0", "CC0 1.0", BASE + "peaceful-drift-lofi-nostalgic-calm/"),
        new Track("music_lucid", "Lucid", "HoliznaCC0", "CC0 1.0", BASE + "lucid-lofi-dreamy-chill/")
    };

    static String title(Uri uri) {
        String value = uri.toString();
        for (Track track : TRACKS) if (track.uri().equals(value)) return track.title;
        return null;
    }

    static String credits() {
        StringBuilder text = new StringBuilder(tr(R.string.common_music_credits)).append("\n");
        for (Track track : TRACKS) {
            text.append("\n").append(track.title).append(" — ").append(track.artist)
                    .append(" · ").append(track.license).append("\n").append(track.url).append("\n");
        }
        return text.toString();
    }

    private BuiltinMusic() { }
}
