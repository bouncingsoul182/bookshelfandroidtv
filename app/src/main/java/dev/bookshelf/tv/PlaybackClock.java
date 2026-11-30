package dev.bookshelf.tv;

/** Wall-clock listening, deliberately independent of media position and playback speed. */
final class PlaybackClock {
    private long last;
    private boolean playing;
    private double seconds;

    void update(boolean isPlaying, long elapsedRealtime) {
        if (playing && elapsedRealtime >= last) seconds += (elapsedRealtime - last) / 1000.0;
        last = elapsedRealtime;
        playing = isPlaying;
    }

    double seconds() { return seconds; }

    void reset(long elapsedRealtime) {
        seconds = 0;
        last = elapsedRealtime;
        playing = false;
    }
}
