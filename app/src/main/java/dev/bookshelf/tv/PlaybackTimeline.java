package dev.bookshelf.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Converts book positions to player-window positions without accumulating track rounding errors. */
public final class PlaybackTimeline {
    public static final class Track {
        public final double start;
        public final double duration;
        public Track(double start, double duration) {
            if (!Double.isFinite(start) || !Double.isFinite(duration) || start < 0 || duration < 0) {
                throw new IllegalArgumentException("Invalid audio track timing");
            }
            this.start = start;
            this.duration = duration;
        }
    }

    public static final class Position {
        public final int track;
        public final long positionMs;
        Position(int track, double seconds) {
            this.track = track;
            this.positionMs = Math.round(seconds * 1000);
        }
    }

    private final List<Track> tracks;
    public final double duration;

    public PlaybackTimeline(List<Track> tracks, double duration) {
        if (tracks.isEmpty()) throw new IllegalArgumentException("This book has no audio tracks");
        double previous = -1;
        for (Track track : tracks) {
            if (track.start < previous) throw new IllegalArgumentException("Audio tracks are out of order");
            previous = track.start;
        }
        this.tracks = Collections.unmodifiableList(new ArrayList<>(tracks));
        Track last = tracks.get(tracks.size() - 1);
        double trackEnd = last.start + last.duration;
        this.duration = Double.isFinite(duration) && duration > 0 ? Math.max(duration, trackEnd) : trackEnd;
    }

    public double clamp(double seconds) {
        if (Double.isNaN(seconds) || seconds < 0) return 0;
        return Math.min(seconds, duration);
    }

    public Position locate(double seconds) {
        double time = clamp(seconds);
        int low = 0, high = tracks.size();
        // Exact boundaries belong to the following track, including zero-duration tracks.
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (tracks.get(mid).start <= time) low = mid + 1;
            else high = mid;
        }
        int index = Math.max(0, low - 1);
        Track track = tracks.get(index);
        if (time >= track.start + track.duration && index + 1 < tracks.size()) {
            return new Position(index + 1, 0);
        }
        return new Position(index, Math.max(0, Math.min(time - track.start, track.duration)));
    }

    public double global(int trackIndex, long positionMs) {
        int index = Math.max(0, Math.min(trackIndex, tracks.size() - 1));
        Track track = tracks.get(index);
        return clamp(track.start + Math.max(0, Math.min(positionMs / 1000.0, track.duration)));
    }

    public double progress(double seconds) {
        return duration > 0 ? clamp(seconds) / duration : 0;
    }

    public double fromProgress(int progress, int maximum) {
        return maximum > 0 ? duration * Math.max(0, Math.min(progress, maximum)) / maximum : 0;
    }
}
