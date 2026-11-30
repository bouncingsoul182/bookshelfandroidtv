package dev.bookshelf.tv;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class PlaybackTimelineTest {
    private PlaybackTimeline book() {
        return new PlaybackTimeline(Arrays.asList(new PlaybackTimeline.Track(0, 10.25),
                new PlaybackTimeline.Track(10.25, 20.5), new PlaybackTimeline.Track(30.75, 4.25)), 35);
    }

    @Test public void exactBoundaryResumesAtNextTrack() {
        PlaybackTimeline.Position at = book().locate(10.25);
        assertEquals(1, at.track);
        assertEquals(0, at.positionMs);
        assertEquals(10.25, book().global(at.track, at.positionMs), 0.00001);
    }

    @Test public void fractionalOffsetsRemainAuthoritative() {
        PlaybackTimeline.Position at = book().locate(31.875);
        assertEquals(2, at.track);
        assertEquals(1125, at.positionMs);
        assertEquals(31.875, book().global(at.track, at.positionMs), 0.00001);
    }

    @Test public void exactEndStaysAtLastTrackEndAndHasFullProgress() {
        PlaybackTimeline.Position at = book().locate(35);
        assertEquals(2, at.track);
        assertEquals(4250, at.positionMs);
        assertEquals(35, book().global(at.track, at.positionMs), 0);
        assertEquals(1, book().progress(35), 0);
        assertEquals(35, book().fromProgress(10000, 10000), 0);
    }

    @Test public void outOfRangeSeeksAreClamped() {
        assertEquals(0, book().locate(-30).positionMs);
        assertEquals(0, book().locate(Double.NaN).positionMs);
        assertEquals(4250, book().locate(Double.POSITIVE_INFINITY).positionMs);
        assertEquals(0, book().global(0, -1000), 0);
        assertEquals(35, book().global(2, Long.MAX_VALUE), 0);
        assertEquals(0, book().fromProgress(-10, 10000), 0);
        assertEquals(35, book().fromProgress(20000, 10000), 0);
    }

    @Test public void progressRoundTripsAcrossTrackBoundaries() {
        PlaybackTimeline timeline = book();
        for (int progress : new int[]{0, 100, 2929, 5000, 8786, 9999, 10000}) {
            double seconds = timeline.fromProgress(progress, 10000);
            PlaybackTimeline.Position position = timeline.locate(seconds);
            assertEquals(seconds, timeline.global(position.track, position.positionMs), 0.00051);
            assertEquals(progress / 10000.0, timeline.progress(seconds), 0.00001);
        }
    }

    @Test public void gapsDoNotSeekPastThePreviousTrack() {
        PlaybackTimeline timeline = new PlaybackTimeline(Arrays.asList(
                new PlaybackTimeline.Track(0, 10), new PlaybackTimeline.Track(12, 5)), 17);
        PlaybackTimeline.Position at = timeline.locate(11);
        assertEquals(1, at.track);
        assertEquals(0, at.positionMs);
        assertEquals(12, timeline.global(at.track, at.positionMs), 0);
    }

    @Test public void zeroLengthBoundaryTracksAreSkipped() {
        PlaybackTimeline timeline = new PlaybackTimeline(Arrays.asList(new PlaybackTimeline.Track(0, 10),
                new PlaybackTimeline.Track(10, 0), new PlaybackTimeline.Track(10, 5)), 15);
        assertEquals(2, timeline.locate(10).track);
        assertEquals(0, timeline.locate(10).positionMs);
    }

    @Test public void hlsResumeIsNotAddedToBookOffset() {
        PlaybackTimeline timeline = new PlaybackTimeline(Arrays.asList(new PlaybackTimeline.Track(0, 7200)), 7200);
        PlaybackTimeline.Position at = timeline.locate(3600);
        assertEquals(3600000, at.positionMs);
        assertEquals(3600, timeline.global(0, at.positionMs), 0);
    }

    @Test public void unknownBookDurationUsesTrackEnd() {
        PlaybackTimeline timeline = new PlaybackTimeline(Arrays.asList(
                new PlaybackTimeline.Track(0, 10.25), new PlaybackTimeline.Track(10.25, 20.5)), 0);
        assertEquals(30.75, timeline.duration, 0);
        assertEquals(1, timeline.progress(30.75), 0);
    }

    @Test(expected = IllegalArgumentException.class) public void unorderedTracksAreRejected() {
        new PlaybackTimeline(Arrays.asList(new PlaybackTimeline.Track(20, 5), new PlaybackTimeline.Track(0, 10)), 25);
    }

    @Test(expected = IllegalArgumentException.class) public void invalidTimingIsRejected() {
        new PlaybackTimeline.Track(Double.NaN, 5);
    }
}
