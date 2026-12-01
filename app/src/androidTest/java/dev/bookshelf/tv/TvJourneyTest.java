package dev.bookshelf.tv;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** Requires a disposable real Audiobookshelf server; never use personal listening history. */
@androidx.media3.common.util.UnstableApi
public class TvJourneyTest {
    private final Instrumentation instrumentation=InstrumentationRegistry.getInstrumentation();
    private final Context context=instrumentation.getTargetContext();
    private final UiDevice device=UiDevice.getInstance(instrumentation);
    private final String pkg="dev.bookshelf.tv";
    private static final long WAIT=15000;

    @Test public void remoteLibrarySeriesPlaybackAndPersistence() throws Exception {
        Bundle args=InstrumentationRegistry.getArguments();
        String server=args.getString("server"),username=args.getString("username"),password=args.getString("password");
        org.junit.Assume.assumeTrue("Pass dedicated test-server credentials to run TV integration",server!=null&&username!=null&&password!=null);
        instrumentation.runOnMainSync(() -> PlaybackService.shutdown(context));
        ApiClient api=ApiClient.get(context); api.clearSession();
        context.startActivity(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));
        input("server_url",server);
        input("username",username);
        input("password",password);
        device.findObject(By.res(pkg,"sign_in")).click();
        assertTrue("Authenticated home appears",device.wait(Until.hasObject(By.text("A good place to get lost.")),WAIT));
        assertTrue("Native login stores a session",api.isLoggedIn());
        ApiClient restored=new ApiClient(new SecureStore(context),api.preferences(),api.deviceId());
        assertTrue("Encrypted disk session can be restored",restored.isLoggedIn());
        assertEquals("Restored credentials authenticate with the real server",username,restored.user().optString("username"));
        capture("home");

        JSONObject libs=api.getObject("/api/libraries"); JSONArray libraries=libs.getJSONArray("libraries");
        String libId="";for(int i=0;i<libraries.length();i++){JSONObject lib=libraries.getJSONObject(i);if("book".equals(lib.optString("mediaType"))){libId=lib.getString("id");break;}}
        assertFalse("Test library exists",libId.isEmpty());
        JSONObject seriesPage=api.getObject("/api/libraries/"+ApiClient.enc(libId)+"/series?limit=10");
        JSONObject series=seriesPage.getJSONArray("results").getJSONObject(0); String seriesName=series.getString("name");
        String filter="series."+android.util.Base64.encodeToString(series.getString("id").getBytes(java.nio.charset.StandardCharsets.UTF_8),android.util.Base64.NO_WRAP);
        JSONObject items=api.getObject("/api/libraries/"+ApiClient.enc(libId)+"/items?limit=40&sort=sequence&filter="+ApiClient.enc(filter));
        JSONArray books=items.getJSONArray("results");assertTrue("Fixture has multi-book series",books.length()>=2);
        JSONObject book=books.getJSONObject(0);String bookId=book.getString("id"),title=book.getJSONObject("media").getJSONObject("metadata").getString("title");

        activate("Series"); assertTrue(device.wait(Until.hasObject(By.text("Explore series")),WAIT));
        UiObject2 seriesCard=device.wait(Until.findObject(By.desc(seriesName)),WAIT);assertNotNull("Series cover card appears",seriesCard);
        activateDescription(seriesName); assertTrue(device.wait(Until.hasObject(By.res(pkg,"screen_title").text(seriesName)),WAIT));
        UiObject2 bookCard=device.wait(Until.findObject(By.desc(title)),WAIT); assertNotNull("Series includes the first book",bookCard);
        capture("series");
        activateDescription(title); assertTrue(device.wait(Until.hasObject(By.res(pkg,"play_book")),WAIT));
        activateId(R.id.play_book);
        assertTrue("Playback controls appear",device.wait(Until.hasObject(By.res(pkg,"player_play")),WAIT));
        await(() -> PlaybackService.active!=null,5000);
        assertTrue("Real audio reaches playing state",device.wait(Until.hasObject(By.text("NOW PLAYING")),WAIT));
        assertTrue("Play/pause is the initial remote target",device.wait(Until.hasObject(By.res(pkg,"player_play").desc("Pause").focused(true)),WAIT));
        capture("player");
        // Pause using a physical media key, then seek using the remote-focusable control.
        device.pressKeyCode(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
        assertTrue("The media key pauses playback",device.wait(Until.hasObject(By.text("PAUSED")),WAIT));
        instrumentation.runOnMainSync(() -> assertEquals("Paused control offers Play",
                "Play", ActivityTracker.current.findViewById(R.id.player_play).getContentDescription()));
        device.pressDPadUp();
        assertTrue("Up from play focuses the timeline",device.wait(Until.hasObject(By.res(pkg,"player_seek").focused(true)),WAIT));
        instrumentation.runOnMainSync(() -> PlaybackService.active.seek(40));
        device.pressDPadRight();
        instrumentation.runOnMainSync(() -> assertEquals("Right on the focused timeline advances 30 seconds",70,PlaybackService.active.position(),1));
        device.pressDPadLeft();
        instrumentation.runOnMainSync(() -> assertEquals("Left on the focused timeline rewinds 30 seconds",40,PlaybackService.active.position(),1));
        device.pressDPadDown();
        assertTrue("Down returns focus to play",device.wait(Until.hasObject(By.res(pkg,"player_play").focused(true)),WAIT));
        device.pressDPadRight();
        assertTrue("Right from play focuses the skip button",device.wait(Until.hasObject(By.desc("Forward 30s").focused(true)),WAIT));
        device.pressDPadCenter();
        instrumentation.runOnMainSync(() -> assertEquals("Skip button advances 30 seconds",70,PlaybackService.active.position(),1));
        device.pressDPadCenter();
        instrumentation.runOnMainSync(() -> assertEquals("Seek crosses into the next physical audio track",100,PlaybackService.active.position(),1));
        device.pressBack();
        assertTrue("Back returns to book detail",device.wait(Until.hasObject(By.res(pkg,"play_book")),WAIT));
        assertNotNull("Browsing does not destroy playback",PlaybackService.active);
        activateId(R.id.play_book);
        assertTrue("Resume opens the existing paused book and plays it",device.wait(Until.hasObject(By.text("NOW PLAYING")),WAIT));
        instrumentation.runOnMainSync(() -> assertTrue("Reopening the same book preserves its position",PlaybackService.active.position()>=99));
        device.pressKeyCode(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
        device.pressBack();
        activate("Now playing");assertTrue(device.wait(Until.hasObject(By.desc("Stop playback")),WAIT));
        device.findObject(By.desc("Stop playback")).click();
        await(() -> PlaybackService.active==null,5000);
        // Server must have received the seek, not just a local UI update.
        await(() -> {try{return api.getObject("/api/me/progress/"+ApiClient.enc(bookId)).optDouble("currentTime")>=99;}catch(Exception e){return false;}},10000);
        JSONObject saved=api.getObject("/api/me/progress/"+ApiClient.enc(bookId));assertTrue("Multi-track seek synchronizes real server progress",saved.optDouble("currentTime")>=99);
        device.pressBack();
        activate("Search"); assertTrue(device.wait(Until.hasObject(By.res(pkg,"search_query")),WAIT));
        device.findObject(By.res(pkg,"search_query")).setText(title);
        activate("Find books");
        assertNotNull("Search finds the real audiobook",device.wait(Until.findObject(By.desc(title)),WAIT));
    }
    private void input(String id,String text) throws Exception {
        UiObject2 field=device.wait(Until.findObject(By.res(pkg,id)),WAIT);assertNotNull("Input is visible: "+id,field);field.setText(text);
        instrumentation.runOnMainSync(() -> ((android.view.inputmethod.InputMethodManager)context.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(ActivityTracker.current.getWindow().getDecorView().getWindowToken(),0));
        device.waitForIdle();
    }
    private void capture(String name) throws Exception {device.executeShellCommand("screencap -p /sdcard/Download/bookshelf-"+name+".png");}
    private interface Condition { boolean done(); }
    private void await(Condition condition,long timeout) throws Exception {long end=System.currentTimeMillis()+timeout;while(System.currentTimeMillis()<end){if(condition.done())return;Thread.sleep(100);}fail("Condition not satisfied within "+timeout+"ms");}
    private void activateId(int id) throws Exception {device.pressDPadLeft();instrumentation.runOnMainSync(() -> {android.app.Activity a=ActivityTracker.current;assertNotNull(a);View view=a.findViewById(id);assertNotNull(view);assertTrue("Control accepts remote focus",view.requestFocus());});device.pressDPadCenter();device.waitForIdle();}
    private void activate(String label) throws Exception {
        device.pressDPadLeft();
        instrumentation.runOnMainSync(() -> {android.app.Activity a=ActivityTracker.current;assertNotNull("Activity tracked",a);View view=findText(a.getWindow().getDecorView(),label);assertNotNull("Focusable control: "+label,view);assertTrue(view.requestFocus());}); device.pressDPadCenter();device.waitForIdle();
    }
    private void activateDescription(String label) throws Exception {
        device.pressDPadLeft();
        instrumentation.runOnMainSync(() -> {View view=findDescription(ActivityTracker.current.getWindow().getDecorView(),label);assertNotNull(view);assertTrue(view.requestFocus());});device.pressDPadCenter();device.waitForIdle();
    }
    private View findDescription(View v,String text){if(text.contentEquals(v.getContentDescription()==null?"":v.getContentDescription())&&v.isFocusable())return v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View found=findDescription(g.getChildAt(i),text);if(found!=null)return found;}}return null;}
    private View findText(View v,String text){if(v instanceof TextView&&text.contentEquals(((TextView)v).getText())&&v.isFocusable())return v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View found=findText(g.getChildAt(i),text);if(found!=null)return found;}}return null;}
    private static class ActivityTracker {static volatile android.app.Activity current;}
    @org.junit.Before public void trackActivities(){
        previousIdleTimeout=androidx.test.uiautomator.Configurator.getInstance().getWaitForIdleTimeout();
        androidx.test.uiautomator.Configurator.getInstance().setWaitForIdleTimeout(200);
        callbacks=new android.app.Application.ActivityLifecycleCallbacks(){
            public void onActivityResumed(android.app.Activity a){ActivityTracker.current=a;}
            public void onActivityCreated(android.app.Activity a,Bundle b){}public void onActivityStarted(android.app.Activity a){}public void onActivityPaused(android.app.Activity a){}public void onActivityStopped(android.app.Activity a){}public void onActivitySaveInstanceState(android.app.Activity a,Bundle b){}public void onActivityDestroyed(android.app.Activity a){}
        };
        ((android.app.Application)context.getApplicationContext()).registerActivityLifecycleCallbacks(callbacks);
    }
    private android.app.Application.ActivityLifecycleCallbacks callbacks;
    private long previousIdleTimeout;
    @org.junit.After public void cleanup() throws Exception {capture("final");((android.app.Application)context.getApplicationContext()).unregisterActivityLifecycleCallbacks(callbacks);ActivityTracker.current=null;androidx.test.uiautomator.Configurator.getInstance().setWaitForIdleTimeout(previousIdleTimeout);}
}
