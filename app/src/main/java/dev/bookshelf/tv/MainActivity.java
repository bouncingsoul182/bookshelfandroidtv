package dev.bookshelf.tv;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static dev.bookshelf.tv.TvUi.*;

@androidx.media3.common.util.UnstableApi
public final class MainActivity extends Activity {
    private ApiClient api;
    private ImageLoader images;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Route> history = new ArrayDeque<>();
    private final Map<String, JSONObject> progress = new HashMap<>();
    private final Map<String, View> focusTargets = new HashMap<>();
    private final List<JSONObject> libraries = new ArrayList<>();
    private String libraryId = "", libraryName = "Your library";
    private LinearLayout content, nav;
    private final Map<String, Button> destinations = new HashMap<>();
    private Button nowPlaying;
    private ScrollView scroll;
    private Route route;
    private int generation;
    private boolean destroyed, firstResume = true;
    private static final int PAGE_SIZE = 40;

    private static final class Route {
        String kind, title, id = "", filter = "", sort = "media.metadata.title", query = "", focus = "";
        int page, y;
        boolean desc;
        Route(String kind, String title) { this.kind = kind; this.title = title; }
        Route copy() { Route r = new Route(kind,title); r.id=id; r.filter=filter; r.sort=sort; r.query=query; r.page=page; r.desc=desc; return r; }
        Bundle save() { Bundle b = new Bundle(); b.putString("kind",kind); b.putString("title",title); b.putString("id",id); b.putString("filter",filter); b.putString("sort",sort); b.putString("query",query); b.putString("focus",focus); b.putInt("page",page); b.putInt("y",y); b.putBoolean("desc",desc); return b; }
        static Route load(Bundle b) { Route r = new Route(b.getString("kind","home"),b.getString("title","Listen something wonderful.")); r.id=b.getString("id",""); r.filter=b.getString("filter",""); r.sort=b.getString("sort","media.metadata.title"); r.query=b.getString("query",""); r.focus=b.getString("focus",""); r.page=b.getInt("page"); r.y=b.getInt("y"); r.desc=b.getBoolean("desc"); return r; }
    }
    @FunctionalInterface private interface Request<T> { T run() throws Exception; }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        api = ApiClient.get(this); images = new ImageLoader(api);
        if (saved != null && saved.getBundle("route") != null) route = Route.load(saved.getBundle("route"));
        if (api.isLoggedIn()) bootstrap(); else loginScreen();
    }
    @Override protected void onResume() {
        super.onResume();
        if (!firstResume && api.isLoggedIn() && route != null && (route.kind.equals("detail") || route.kind.equals("home"))) render();
        firstResume = false;
        updateNowPlaying();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        remember(); if (route != null) out.putBundle("route",route.save()); super.onSaveInstanceState(out);
    }
    @Override protected void onDestroy() { destroyed=true; generation++; images.close(); io.shutdownNow(); main.removeCallbacksAndMessages(null); super.onDestroy(); }

    private <T> void request(Request<T> work, Consumer<T> success) { request(work,success,this::failure); }
    private <T> void request(Request<T> work, Consumer<T> success, Consumer<Exception> fail) {
        int ticket = generation;
        io.execute(() -> { try { T result=work.run(); main.post(() -> { if (!destroyed && generation==ticket) success.accept(result); }); }
            catch (Exception e) { main.post(() -> { if (!destroyed && generation==ticket) fail.accept(e); }); } });
    }
    private void loginScreen() {
        generation++; route=null; history.clear();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        LinearLayout root = vertical(this); root.setGravity(Gravity.CENTER);
        root.setBackground(backdrop(0xff28332f));
        ScrollView loginScroll = new ScrollView(this); loginScroll.setFillViewport(true); loginScroll.addView(root);
        setContentView(loginScroll);
        LinearLayout panel = vertical(this); panel.setPadding(dp(this,32),dp(this,24),dp(this,32),dp(this,24));
        panel.setBackground(shape(SURFACE,20,0,this));
        int width = Math.min(520, getResources().getConfiguration().screenWidthDp - 48);
        root.addView(panel,new LinearLayout.LayoutParams(dp(this,width),-2));
        panel.addView(eyebrow(this,"BOOKSHELF TV",12,GOLD),margin(this,-1,-2,0,14));
        panel.addView(heading(this,"Your library. Your listening room.",28),margin(this,-1,-2,0,8));
        panel.addView(text(this,"Connect to your Audiobookshelf server",15,MUTED),margin(this,-1,-2,0,18));
        EditText server=field(panel,"Server URL · https://books.example.com",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        server.setId(R.id.server_url); server.setText(api.preferences().getString("last_server", ""));
        EditText username=field(panel,"Username",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD); username.setId(R.id.username);
        EditText password=field(panel,"Password",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD); password.setId(R.id.password); password.setImeOptions(EditorInfo.IME_ACTION_DONE);
        TextView error=text(this,"Use HTTPS outside your home network. HTTP sends credentials unencrypted.",12,MUTED); panel.addView(error,margin(this,-1,-2,0,10));
        Button signIn=button(this,"Connect to library",() -> {}); signIn.setId(R.id.sign_in); panel.addView(signIn,margin(this,-1,46,0,0));
        Runnable submit=() -> {
            String address=server.getText().toString().trim(), user=username.getText().toString().trim(), pass=password.getText().toString();
            if (address.isEmpty() || user.isEmpty()) { error.setText("Enter your server URL and username."); return; }
            signIn.setEnabled(false); error.setText("Connecting securely to your server…");
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(password.getWindowToken(),0);
            request(() -> { api.login(address,user,pass); return true; }, ignored -> { password.setText(""); api.preferences().edit().putString("last_server",api.server()).apply(); bootstrap(); }, e -> { signIn.setEnabled(true); error.setText(message(e)); signIn.requestFocus(); });
        };
        signIn.setOnClickListener(v -> submit.run());
        password.setOnEditorActionListener((v,action,event) -> { if(action==EditorInfo.IME_ACTION_DONE) { submit.run(); return true; } return false; });
        server.requestFocus();
    }
    private EditText field(LinearLayout parent,String hint,int input) {
        EditText e=new EditText(this); e.setSingleLine(true); e.setTextColor(TEXT); e.setHintTextColor(MUTED); e.setTextSize(15); e.setHint(hint); e.setInputType(input);
        e.setPadding(dp(this,14),0,dp(this,14),0); focusable(e,BG); parent.addView(e,margin(this,-1,46,0,10)); return e;
    }
    private void bootstrap() {
        shell(); content.addView(heading(this,"Opening your library…",26));
        request(() -> {
            JSONObject result=api.getObject("/api/libraries"); JSONObject me=api.user();
            return new JSONObject[]{result,me};
        }, result -> {
            libraries.clear(); JSONArray all=result[0].optJSONArray("libraries");
            if (all!=null) for(int i=0;i<all.length();i++) { JSONObject lib=all.optJSONObject(i); if(lib!=null && "book".equals(lib.optString("mediaType"))) libraries.add(lib); }
            updateProgress(result[1]);
            String selected=api.preferences().getString("library","");
            JSONObject selectedLib=null;
            for(JSONObject lib:libraries) if(lib.optString("id").equals(selected)) selectedLib=lib;
            if(selectedLib==null && !libraries.isEmpty()) selectedLib=libraries.get(0);
            if(selectedLib==null) { content.removeAllViews(); content.addView(heading(this,"No audiobook libraries available",24)); content.addView(text(this,"Ask your Audiobookshelf administrator to grant this account access to a book library.",16,MUTED)); return; }
            selectLibrary(selectedLib); if(route==null) route=homeRoute(); render();
            if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},1);
        });
    }
    private void selectLibrary(JSONObject lib) { libraryId=lib.optString("id"); libraryName=lib.optString("name"); api.preferences().edit().putString("library",libraryId).apply(); }
    private void updateProgress(JSONObject me) {
        progress.clear(); JSONArray entries=me.optJSONArray("mediaProgress"); if(entries==null) return;
        for(int i=0;i<entries.length();i++) { JSONObject p=entries.optJSONObject(i); if(p!=null && (p.isNull("episodeId") || p.optString("episodeId").isEmpty())) progress.put(p.optString("libraryItemId"),p); }
    }
    private Route homeRoute() { return new Route("home","A good place to get lost."); }
    private void shell() {
        generation++; focusTargets.clear(); destinations.clear();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED);
        boolean compact = getResources().getConfiguration().screenHeightDp < 440;
        LinearLayout root = row(this); root.setGravity(Gravity.TOP); root.setBackground(backdrop(0xff232b2e));
        root.setPadding(dp(this,compact?18:32),dp(this,compact?12:24),dp(this,compact?18:32),dp(this,compact?10:18));
        setContentView(root);
        ScrollView rail = new ScrollView(this);
        rail.setFillViewport(true); rail.setVerticalScrollBarEnabled(false);
        root.addView(rail,new LinearLayout.LayoutParams(dp(this,compact?138:168),-1));
        nav=vertical(this); nav.setPadding(0,dp(this,4),dp(this,12),0); rail.addView(nav);
        nav.addView(eyebrow(this,"BOOKSHELF",14,GOLD),margin(this,-1,-2,0,4));
        nav.addView(eyebrow(this,"AUDIOBOOKS / TV",9,MUTED),margin(this,-1,-2,0,compact?12:22));
        int height = compact ? 34 : 42;
        navButton("home","Home",height,() -> navigate(homeRoute(),false));
        navButton("books","Library",height,() -> navigate(new Route("books","All audiobooks"),false));
        navButton("series","Series",height,() -> navigate(new Route("series","Explore series"),false));
        navButton("authors","Authors",height,() -> navigate(new Route("authors","By author"),false));
        navButton("collections","Collections",height,() -> navigate(new Route("collections","Your collections"),false));
        navButton("search","Search",height,() -> navigate(new Route("search","Find your next listen"),false));
        View spacer=new View(this); nav.addView(spacer,new LinearLayout.LayoutParams(1,0,1));
        nowPlaying = navButton(null,"Now playing",height,() -> startActivity(new Intent(this,PlaybackActivity.class)));
        navButton("settings","Settings",height,() -> navigate(new Route("settings","Your listening room"),false));
        scroll=new ScrollView(this); scroll.setClipToPadding(false); scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(0,-1,1));
        content=vertical(this); content.setPadding(dp(this,compact?8:16),0,dp(this,4),dp(this,24)); scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
    }
    private Button navButton(String destination,String title,int height,Runnable action) {
        Button b=button(this,title,Color.TRANSPARENT,action);
        b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL); b.setTextSize(14);
        nav.addView(b,margin(this,-1,height,0,3));
        if (destination!=null) destinations.put(destination,b);
        return b;
    }
    private void remember() {
        if(route==null || scroll==null) return; route.y=scroll.getScrollY(); View f=getCurrentFocus();
        for(Map.Entry<String,View> e:focusTargets.entrySet()) if(e.getValue()==f) { route.focus=e.getKey(); break; }
    }
    private void navigate(Route r,boolean push) { remember(); if(push && route!=null) history.push(route); else history.clear(); route=r; render(); }
    private void render() {
        if(route==null) return;
        generation++; focusTargets.clear(); content.removeAllViews();
        TextView libraryLabel=eyebrow(this,libraryName.toUpperCase(java.util.Locale.ROOT),11,GOLD);
        content.addView(libraryLabel,margin(this,-1,-2,0,8));
        int titleSize = getResources().getConfiguration().screenHeightDp < 440 ? 29 : 36;
        TextView title=heading(this,route.title,titleSize); title.setId(R.id.screen_title); content.addView(title,margin(this,-1,-2,0,16));
        Route top = history.peekLast();
        String destination = top == null ? route.kind : top.kind;
        destinations.forEach((kind, button) -> button.setSelected(kind.equals(destination)));
        updateNowPlaying();
        switch(route.kind) {
            case "home": loadHome(); break;
            case "books": loadBooks(); break;
            case "series": loadSeries(); break;
            case "authors": loadAuthors(); break;
            case "collections": loadCollections(); break;
            case "search": searchScreen(); break;
            case "detail": loadDetail(); break;
            case "settings": settings(); break;
            default: failure(new IllegalStateException("Unknown page"));
        }
    }

    private void updateNowPlaying() {
        PlaybackService playback = PlaybackService.active;
        if (nowPlaying != null) nowPlaying.setTextColor(playback != null && playback.itemId() != null ? GOLD : TEXT);
    }
    private void loading() { ProgressBar p=new ProgressBar(this); content.addView(p,margin(this,36,36,0,10)); }
    private void removeLoading() { for(int i=content.getChildCount()-1;i>=0;i--) if(content.getChildAt(i) instanceof ProgressBar) content.removeViewAt(i); }
    private void loadHome() {
        content.addView(text(this,"Pick up where you left off, or start a new adventure.",15,MUTED),margin(this,-1,-2,0,18)); loading();
        request(() -> { JSONObject me=api.user(); JSONArray shelves=api.getArray(libPath()+"/personalized?limit=12"); return new Object[]{me,shelves}; }, data -> {
            removeLoading(); updateProgress((JSONObject)data[0]); JSONArray shelves=(JSONArray)data[1]; int shown=0;
            for(int i=0;i<shelves.length();i++) { JSONObject shelf=shelves.optJSONObject(i); if(shelf==null) continue;
                String type=shelf.optString("type"); JSONArray entries=shelf.optJSONArray("entities"); if(entries==null||entries.length()==0)continue;
                if(type.equals("book")||type.equals("series")) { shelf(shelf.optString("label","Recommended"),entries,type.equals("series")); shown++; }
            }
            if(shown==0) { content.addView(text(this,"Your next story is waiting in the library.",18,MUTED)); content.addView(button(this,"Browse all audiobooks",() -> navigate(new Route("books","All audiobooks"),false)),margin(this,230,46,0,12)); }
            restoreFocus();
        });
    }
    private String libPath() { return "/api/libraries/"+ApiClient.enc(libraryId); }
    private void shelf(String title,JSONArray entries,boolean series) {
        content.addView(heading(this,title,21),margin(this,-1,-2,0,10));
        HorizontalScrollView horizontal=new HorizontalScrollView(this); horizontal.setClipToPadding(false); horizontal.setHorizontalScrollBarEnabled(false);
        LinearLayout row=row(this); row.setGravity(Gravity.TOP); row.setPadding(dp(this,3),dp(this,3),dp(this,3),dp(this,8)); horizontal.addView(row);
        for(int i=0;i<entries.length();i++) { JSONObject entry=entries.optJSONObject(i); if(entry==null)continue; row.addView(card(entry,series),margin(this,132,202,12,0)); }
        content.addView(horizontal,margin(this,-1,218,0,20));
    }
    private void loadBooks() {
        LinearLayout controls=row(this);
        controls.addView(button(this,"Sort",this::sortDialog),margin(this,-2,40,8,8));
        controls.addView(button(this,route.filter.isEmpty()?"Filter":"Change filter",this::filterDialog),margin(this,-2,40,8,8));
        if(!route.filter.isEmpty()) controls.addView(button(this,"Clear",() -> { route.filter=""; route.id=""; route.title="All audiobooks"; route.page=0; render(); }),margin(this,-2,40,0,8));
        content.addView(controls); loading();
        String path=libPath()+"/items?limit="+PAGE_SIZE+"&page="+route.page+"&minified=1&sort="+ApiClient.enc(route.sort)+"&desc="+(route.desc?1:0)+"&include=progress";
        if(!route.filter.isEmpty())path+="&filter="+ApiClient.enc(route.filter);
        String endpoint=path;
        request(() -> { JSONObject me=api.user(); JSONObject result=api.getObject(endpoint); return new JSONObject[]{me,result}; }, result -> { updateProgress(result[0]); removeLoading(); grid(result[1].optJSONArray("results"),false); pagination(result[1].optInt("total")); restoreFocus(); });
    }
    private void loadSeries() { loading(); request(() -> api.getObject(libPath()+"/series?limit="+PAGE_SIZE+"&page="+route.page), result -> {removeLoading(); grid(result.optJSONArray("results"),true); pagination(result.optInt("total")); restoreFocus();}); }
    private void loadAuthors() { loading(); request(() -> api.getObject(libPath()+"/authors?limit="+PAGE_SIZE+"&page="+route.page+"&sort=name"), result -> {
        removeLoading(); JSONArray entries=result.optJSONArray("authors"); if(entries==null) entries=result.optJSONArray("results");
        if(entries==null||entries.length()==0) empty("No authors in this library.");
        else for(int i=0;i<entries.length();i++) { JSONObject author=entries.optJSONObject(i); if(author==null) continue; String id=author.optString("id"),name=author.optString("name");
            Button b=button(this,name+"   ·   "+author.optInt("numBooks")+" books",() -> filtered("authors",id,name)); register("author:"+id,b); content.addView(b,margin(this,-1,46,0,8)); }
        pagination(result.optInt("total",entries==null?0:entries.length())); restoreFocus();
    }); }
    private void loadCollections() { loading();
        if(!route.id.isEmpty()) { request(() -> api.getObject("/api/collections/"+ApiClient.enc(route.id)), result -> { removeLoading(); grid(result.optJSONArray("books"),false); restoreFocus(); }); return; }
        request(() -> api.getObject(libPath()+"/collections?limit="+PAGE_SIZE+"&page="+route.page),result -> { removeLoading(); JSONArray entries=result.optJSONArray("results");
            if(entries==null||entries.length()==0)empty("No collections yet. Create one in your Audiobookshelf web client.");
            else for(int i=0;i<entries.length();i++) { JSONObject collection=entries.optJSONObject(i); if(collection==null)continue; String id=collection.optString("id"),name=collection.optString("name");
                Button b=button(this,name,() -> { Route r=new Route("collections",name); r.id=id; navigate(r,true); }); register("collection:"+id,b); content.addView(b,margin(this,-1,46,0,8)); }
            pagination(result.optInt("total")); restoreFocus();
        });
    }
    private void grid(JSONArray entries,boolean series) {
        if(entries==null||entries.length()==0) { empty("Nothing here yet. Try a different filter or library."); return; }
        int available = scroll.getWidth() - content.getPaddingStart() - content.getPaddingEnd();
        if (available <= 0) available = getResources().getDisplayMetrics().widthPixels - dp(this,252);
        int columns=Math.max(2,Math.min(6,available/dp(this,144))); int width=available/columns-dp(this,12);
        GridLayout grid=new GridLayout(this); grid.setColumnCount(columns); grid.setPadding(dp(this,3),dp(this,3),0,dp(this,8));
        for(int i=0;i<entries.length();i++) { JSONObject entry=entries.optJSONObject(i); if(entry==null)continue;
            GridLayout.LayoutParams p=new GridLayout.LayoutParams(); p.width=width; p.height=dp(this,218); p.setMargins(0,0,dp(this,10),dp(this,12)); grid.addView(card(entry,series),p); }
        content.addView(grid,new LinearLayout.LayoutParams(-1,-2));
    }
    private View card(JSONObject entry,boolean series) {
        String id=entry.optString("id"), title=series?entry.optString("name","Untitled series"):meta(entry).optString("title","Untitled audiobook");
        LinearLayout card=vertical(this); focusable(card); card.setPadding(dp(this,6),dp(this,6),dp(this,6),dp(this,7)); card.setContentDescription(title);
        FrameLayout art=new FrameLayout(this); art.setBackground(shape(0xff333f46,9,0,this)); art.setClipToOutline(true);
        TextView placeholder=ellipsis(this,title,16,TEXT,3); placeholder.setGravity(Gravity.CENTER); placeholder.setPadding(dp(this,10),dp(this,8),dp(this,10),dp(this,8)); art.addView(placeholder,new FrameLayout.LayoutParams(-1,-1));
        ImageView image=new ImageView(this); image.setScaleType(ImageView.ScaleType.CENTER_CROP); art.addView(image,new FrameLayout.LayoutParams(-1,-1));
        card.addView(art,new LinearLayout.LayoutParams(-1,0,1));
        String coverId=id;
        if(series) { JSONArray books=entry.optJSONArray("books"); if(books!=null && books.optJSONObject(0)!=null)coverId=books.optJSONObject(0).optString("id"); else coverId=""; }
        if(!coverId.isEmpty())images.load(coverId,image,320);
        TextView label=ellipsis(this,title,13,TEXT,2); label.setTypeface(Typeface.DEFAULT,Typeface.BOLD); label.setPadding(0,dp(this,6),0,0); card.addView(label,new LinearLayout.LayoutParams(-1,dp(this,39)));
        JSONObject p=progress.get(id); String sub;
        if(series) { JSONArray books=entry.optJSONArray("books"); sub=entry.optInt("numBooks",books==null?0:books.length())+" books"; }
        else sub=p!=null&&p.optBoolean("isFinished")?"Finished":author(entry);
        card.addView(ellipsis(this,sub,11,MUTED,1),new LinearLayout.LayoutParams(-1,dp(this,18)));
        if(p!=null&&!series && !p.optBoolean("isFinished") && p.optDouble("progress")>0) {
            ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); bar.setMax(1000); bar.setProgress((int)(p.optDouble("progress")*1000)); card.addView(bar,new LinearLayout.LayoutParams(-1,dp(this,3))); }
        card.setOnClickListener(v -> { if(series) filtered("series",id,title); else { Route r=new Route("detail",title); r.id=id; navigate(r,true); } });
        register((series?"series:":"book:")+id,card); return card;
    }
    private void filtered(String type,String id,String title) {
        Route r=new Route("books",title); r.id=id; r.filter=type+"."+Base64.encodeToString(id.getBytes(StandardCharsets.UTF_8),Base64.NO_WRAP); if(type.equals("series"))r.sort="sequence"; navigate(r,true);
    }
    private void pagination(int total) {
        if(total<=PAGE_SIZE && route.page==0)return;
        LinearLayout row=row(this); row.setPadding(0,dp(this,10),0,dp(this,12));
        if(route.page>0)row.addView(button(this,"Previous",() -> changePage(-1)),margin(this,-2,42,10,0));
        row.addView(text(this,"Page "+(route.page+1)+" of "+Math.max(1,(int)Math.ceil(total/(double)PAGE_SIZE))+"  ·  "+total+" total",13,MUTED),margin(this,-2,-2,14,0));
        if((route.page+1)*PAGE_SIZE<total) { Button next=button(this,"Next",() -> changePage(1)); register("next",next); row.addView(next,margin(this,-2,42,0,0)); }
        content.addView(row);
    }
    private void changePage(int delta) { route.page+=delta; route.y=0; route.focus=""; render(); }
    private void sortDialog() {
        String[] names={"Title · A to Z","Title · Z to A","Author","Recently added","Duration"};
        new AlertDialog.Builder(this).setTitle("Sort audiobooks").setItems(names,(d,which) -> { route.sort=which==2?"media.metadata.authorName":which==3?"addedAt":which==4?"media.duration":"media.metadata.title"; route.desc=which==1||which==3; route.page=0; route.y=0; route.focus=""; render(); }).setNegativeButton("Cancel",null).show();
    }
    private void filterDialog() {
        new AlertDialog.Builder(this).setTitle("Browse by").setItems(new String[]{"Genre","Narrator","Tag","Language"},(d,which) -> {
            String key=new String[]{"genres","narrators","tags","languages"}[which];
            request(() -> api.getObject(libPath()+"/filterdata"),data -> { JSONArray values=data.optJSONArray(key); if(values==null||values.length()==0) { Toast.makeText(this,"No values available",Toast.LENGTH_SHORT).show(); return; }
                String[] names=new String[values.length()]; for(int i=0;i<names.length;i++)names[i]=values.optString(i);
                new AlertDialog.Builder(this).setTitle("Choose "+new String[]{"genre","narrator","tag","language"}[which]).setItems(names,(dialog,index) -> filtered(key,names[index],names[index])).setNegativeButton("Cancel",null).show();
            });
        }).setNegativeButton("Cancel",null).show();
    }
    private void searchScreen() {
        LinearLayout form=row(this); EditText query=new EditText(this); query.setId(R.id.search_query); query.setHint("Title, author, narrator, series…"); query.setHintTextColor(MUTED); query.setTextColor(TEXT); query.setSingleLine(); query.setTextSize(16); query.setImeOptions(EditorInfo.IME_ACTION_SEARCH); query.setInputType(InputType.TYPE_CLASS_TEXT); focusable(query); query.setPadding(dp(this,12),0,dp(this,12),0); query.setText(route.query);
        form.addView(query,new LinearLayout.LayoutParams(0,dp(this,44),1));
        Runnable submit=() -> { String q=query.getText().toString().trim(); if(q.isEmpty()) {query.setError("Enter a search term");return;} route.query=q; route.focus=""; ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(),0); render(); };
        form.addView(button(this,"Find books",submit),margin(this,112,44,0,0)); content.addView(form,margin(this,-1,-2,0,20));
        query.setOnEditorActionListener((v,a,e) -> {if(a==EditorInfo.IME_ACTION_SEARCH){submit.run();return true;}return false;});
        if(route.query.isEmpty()) { query.requestFocus(); return; } loading();
        request(() -> api.getObject(libPath()+"/search?q="+ApiClient.enc(route.query)+"&limit=100"),data -> { removeLoading(); JSONArray matches=data.optJSONArray("book"), books=new JSONArray();
            if(matches!=null)for(int i=0;i<matches.length();i++){JSONObject result=matches.optJSONObject(i);if(result!=null&&result.optJSONObject("libraryItem")!=null)books.put(result.optJSONObject("libraryItem"));}
            content.addView(heading(this,"Audiobooks",20),margin(this,-1,-2,0,12)); grid(books,false);
            JSONArray series=data.optJSONArray("series"); if(series!=null&&series.length()>0) shelf("Matching series",series,true);
            JSONArray authors=data.optJSONArray("authors"); if(authors!=null&&authors.length()>0){content.addView(heading(this,"Matching authors",20),margin(this,-1,-2,0,10));for(int i=0;i<authors.length();i++){JSONObject author=authors.optJSONObject(i);if(author!=null){String id=author.optString("id"),name=author.optString("name");content.addView(button(this,name,() -> filtered("authors",id,name)),margin(this,-1,44,0,8));}}}
            restoreFocus();
        });
    }
    private void loadDetail() { loading(); request(() -> api.getObject("/api/items/"+ApiClient.enc(route.id)+"?expanded=1&include=progress,authors"),this::detail); }
    private void detail(JSONObject book) {
        removeLoading(); JSONObject media=object(book,"media"), metadata=meta(book), p=book.optJSONObject("userMediaProgress"); String id=book.optString("id");
        LinearLayout hero=row(this); hero.setGravity(Gravity.TOP);
        FrameLayout art=new FrameLayout(this); art.setBackground(shape(SURFACE,14,0,this)); art.setClipToOutline(true); ImageView cover=new ImageView(this); cover.setScaleType(ImageView.ScaleType.FIT_CENTER); art.addView(cover,new FrameLayout.LayoutParams(-1,-1)); hero.addView(art,margin(this,184,224,24,0)); images.load(id,cover,600);
        LinearLayout info=vertical(this); hero.addView(info,new LinearLayout.LayoutParams(0,-2,1));
        String subtitle=metadata.optString("subtitle",""); if(!subtitle.isEmpty()&&!subtitle.equals("null"))info.addView(text(this,subtitle,16,MUTED),margin(this,-1,-2,0,8));
        info.addView(text(this,"By "+author(book),18,TEXT),margin(this,-1,-2,0,8));
        String narrators=value(metadata,"narratorName"); if(narrators.isEmpty())narrators=join(metadata.optJSONArray("narrators"),false);
        if(!narrators.isEmpty())info.addView(text(this,"Narrated by "+narrators,14,MUTED),margin(this,-1,-2,0,10));
        double duration=media.optDouble("duration",0), time=p==null?0:p.optDouble("currentTime",0); boolean finished=p!=null&&p.optBoolean("isFinished");
        String year=value(metadata,"publishedYear");
        info.addView(text(this,duration(duration)+(year.isEmpty()?"":"  ·  "+year),14,GOLD),margin(this,-1,-2,0,10));
        if(p!=null) info.addView(text(this,finished?"Finished":duration(time)+" listened · "+duration(Math.max(0,duration-time))+" remaining",13,MUTED),margin(this,-1,-2,0,10));
        LinearLayout actions=row(this);
        boolean playable=media.optInt("numAudioFiles",objectArrayLength(media,"audioFiles"))>0 || objectArrayLength(media,"tracks")>0;
        if(playable&&!book.optBoolean("isMissing")&&!book.optBoolean("isInvalid")) {
            Button play=button(this,finished?"Play again":time>0?"Resume listening":"Start listening",() -> play(id,finished?0:-1)); play.setId(R.id.play_book); register("play",play); actions.addView(play,margin(this,-2,46,8,8));
            if(time>0&&!finished)actions.addView(button(this,"Start over",() -> new AlertDialog.Builder(this).setTitle("Start this audiobook over?").setMessage("Your listening position will return to the beginning.").setPositiveButton("Start over",(d,w) -> play(id,0)).setNegativeButton("Cancel",null).show()),margin(this,-2,46,0,8));
        } else info.addView(text(this,"Audio is unavailable for this item. Check the files on your server.",14,GOLD),margin(this,-1,-2,0,8));
        info.addView(actions);
        Button mark=button(this,finished?"Mark as unfinished":"Mark as finished",() -> {
            if(PlaybackService.active!=null){Toast.makeText(this,"Stop playback before changing completion status.",Toast.LENGTH_LONG).show();return;}
            request(() -> api.patch("/api/me/progress/"+ApiClient.enc(id),ApiClient.json("isFinished",!finished)),ignored -> render());
        }); info.addView(mark,margin(this,-2,40,0,8)); content.addView(hero,margin(this,-1,-2,0,22));
        String description=metadata.optString("description",""); if(!description.isEmpty()&&!description.equals("null")) {content.addView(heading(this,"About this book",20),margin(this,-1,-2,0,9));TextView desc=text(this,Html.fromHtml(description,Html.FROM_HTML_MODE_LEGACY).toString().trim(),15,MUTED);desc.setLineSpacing(dp(this,4),1);content.addView(desc,margin(this,-1,-2,0,20));}
        JSONArray series=metadata.optJSONArray("series"); if(series==null && metadata.optJSONObject("series")!=null)series=new JSONArray().put(metadata.optJSONObject("series"));
        if(series!=null) for(int i=0;i<series.length();i++){JSONObject s=series.optJSONObject(i);if(s==null)continue;String sid=s.optString("id"),name=s.optString("name");content.addView(button(this,"Series: "+name+(s.isNull("sequence")?"":" · Book "+s.optString("sequence")),() -> filtered("series",sid,name)),margin(this,-1,44,0,8));}
        JSONArray authors=metadata.optJSONArray("authors"); if(authors!=null)for(int i=0;i<authors.length();i++){JSONObject a=authors.optJSONObject(i);if(a==null)continue;String aid=a.optString("id"),name=a.optString("name");content.addView(button(this,"More by "+name,() -> filtered("authors",aid,name)),margin(this,-1,44,0,8));}
        JSONArray chapters=media.optJSONArray("chapters"); if(chapters!=null&&chapters.length()>0) {
            content.addView(heading(this,"Chapters",20),margin(this,-1,-2,0,12));
            for(int i=0;i<chapters.length();i++){JSONObject ch=chapters.optJSONObject(i);if(ch==null)continue;double start=ch.optDouble("start");Button b=button(this,duration(start)+"   "+ch.optString("title","Chapter "+(i+1)),() -> play(id,start));content.addView(b,margin(this,-1,42,0,6));}
        }
        restoreFocus();
    }
    private void play(String id,double start) { startActivity(new Intent(this,PlaybackActivity.class).putExtra("itemId",id).putExtra("startTime",start)); }
    private void settings() {
        content.addView(text(this,"Signed in as "+api.username(),18,TEXT),margin(this,-1,-2,0,10)); content.addView(text(this,api.server(),14,MUTED),margin(this,-1,-2,0,20));
        Button switchLibrary=button(this,"Switch library · "+libraryName,() -> {String[] names=new String[libraries.size()];for(int i=0;i<names.length;i++)names[i]=libraries.get(i).optString("name");new AlertDialog.Builder(this).setTitle("Your audiobook libraries").setItems(names,(d,index) -> {selectLibrary(libraries.get(index));navigate(homeRoute(),false);}).setNegativeButton("Cancel",null).show();}); register("libraries",switchLibrary);content.addView(switchLibrary,margin(this,-1,46,0,12));
        content.addView(button(this,"Refresh library",this::bootstrap),margin(this,-1,46,0,12));
        content.addView(button(this,"Sign out",() -> new AlertDialog.Builder(this).setTitle("Sign out?").setMessage("Playback will stop. Your library and listening history stay on your server.").setPositiveButton("Sign out",(d,w) -> {
            PlaybackService.shutdown(this); generation++; content.removeAllViews(); content.addView(text(this,"Signing out…",20,TEXT));
            request(() -> {try {api.logout();} finally {api.clearSession();}return true;},ignored -> loginScreen(),e -> loginScreen());
        }).setNegativeButton("Cancel",null).show()),margin(this,-1,46,0,20));
        content.addView(text(this,"Remote controls\nD-pad: navigate · OK: select · Back: return\nMedia play/pause and rewind/fast-forward work during playback.\n\nBookshelf TV "+BuildConfig.VERSION_NAME+" · Independent Audiobookshelf client\nStreaming requires a connection to your Audiobookshelf server.",14,MUTED)); restoreFocus();
    }
    private void register(String key,View view) {String unique=key;int index=1;while(focusTargets.containsKey(unique))unique=key+"#"+index++;focusTargets.put(unique,view);}
    private void restoreFocus() { content.post(() -> {if(destroyed||route==null)return;View target=focusTargets.get(route.focus);if(target==null&&!focusTargets.isEmpty())for(int i=0;i<content.getChildCount()&&target==null;i++)target=firstFocusable(content.getChildAt(i));if(target!=null)target.requestFocus();scroll.post(() -> scroll.scrollTo(0,route==null?0:route.y));}); }
    private View firstFocusable(View view) {if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View found=firstFocusable(group.getChildAt(i));if(found!=null)return found;}}return view.isFocusable()?view:null;}
    private void empty(String text) {content.addView(TvUi.text(this,text,16,MUTED),margin(this,-1,-2,0,20));}
    private String message(Exception e) {
        if(e instanceof ApiClient.ApiException){int status=((ApiClient.ApiException)e).status;if(status==401)return "Sign-in expired or credentials are incorrect. Please sign in again.";if(status==403)return "This account does not have permission to access this content.";if(status==404)return "Content not found. Check your server URL and library permissions.";if(status==429)return "Too many sign-in attempts. Wait before trying again.";}
        if(e instanceof java.net.UnknownHostException)return "Server not found. Check the address and your network connection.";
        if(e instanceof java.net.SocketTimeoutException)return "The server took too long to respond. Check your connection and retry.";
        if(e instanceof javax.net.ssl.SSLException)return "The server's TLS certificate could not be verified. Use a trusted HTTPS certificate.";
        return e.getMessage()==null?"Could not reach Audiobookshelf. Check your connection and retry.":e.getMessage();
    }
    private void failure(Exception e) {
        removeLoading(); content.addView(text(this,"Unable to load this page",21,TEXT),margin(this,-1,-2,0,10));content.addView(text(this,message(e),15,MUTED),margin(this,-1,-2,0,16));
        Button retry=button(this,"Retry",() -> {if(libraryId.isEmpty())bootstrap();else render();});content.addView(retry,margin(this,160,44,0,10));retry.requestFocus();
        if(e instanceof ApiClient.ApiException&&((ApiClient.ApiException)e).status==401)content.addView(button(this,"Sign in again",() -> {PlaybackService.shutdown(this);api.clearSession();loginScreen();}),margin(this,160,44,0,0));
    }
    @Override public void onBackPressed() { if(!history.isEmpty()) { remember();route=history.pop();render(); } else if(route!=null&&!route.kind.equals("home"))navigate(homeRoute(),false);else if(route!=null)new AlertDialog.Builder(this).setTitle("Leave Bookshelf TV?").setMessage("Audio keeps playing. Stop it from Now playing if you want to end your session.").setPositiveButton("Leave",(d,w) -> finish()).setNegativeButton("Stay",null).show();else super.onBackPressed(); }
    private static JSONObject object(JSONObject o,String key) {JSONObject value=o.optJSONObject(key);return value==null?new JSONObject():value;}
    private static JSONObject meta(JSONObject book) {return object(object(book,"media"),"metadata");}
    private static String author(JSONObject book) {JSONObject m=meta(book);String a=value(m,"authorName");if(a.isEmpty())a=join(m.optJSONArray("authors"),true);return a.isEmpty()?"Unknown author":a;}
    private static String join(JSONArray array,boolean objects) {if(array==null)return "";StringBuilder s=new StringBuilder();for(int i=0;i<array.length();i++){String v=objects?array.optJSONObject(i)==null?"":array.optJSONObject(i).optString("name"):array.optString(i);if(v.isEmpty())continue;if(s.length()>0)s.append(", ");s.append(v);}return s.toString();}
    private static int objectArrayLength(JSONObject object,String key){JSONArray a=object.optJSONArray(key);return a==null?0:a.length();}
    private static String value(JSONObject object,String key){return object.isNull(key)?"":object.optString(key,"");}
}
