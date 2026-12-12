package dev.foldlauncher;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Pick a picture, see home's clock and names over it, set how strongly it is veiled, then save. Nothing changes until Use.
 * The one slider is the paper veil for a light picture and the dimming for a dark one.
 */
public class WallpaperActivity extends Activity {
    private static final int PICK_IMAGE=81;
    private PaperBackdrop preview;
    private TextView apply,choose,plain,status,veilLabel;
    private final java.util.List<TextView> sampleText=new java.util.ArrayList<>();
    private SeekBar veil;
    private Uri selected;
    private Bitmap image;
    private boolean saving,clearing;
    private int generation;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root=new FrameLayout(this);
        preview=new PaperBackdrop(this);preview.setContentDescription(getString(R.string.wallpaper_preview));
        root.addView(preview,new FrameLayout.LayoutParams(-1,-1));

        // A sample of home so the veil can be judged against real text.
        LinearLayout sample=column();sample.setPadding(dp(28),dp(24),dp(28),0);
        TextView clock=Paper.serif(this,"09:05",92,300);clock.setLetterSpacing(-.04f);sample.addView(clock);sampleText.add(clock);
        for(String name:new String[]{"Mail","Messages","Browser"}) {
            TextView row=Paper.serif(this,name,26,300);row.setPadding(0,dp(10),0,dp(10));
            row.setBackground(Paper.ruled(this,Paper.RULE,dp(1)));sample.addView(row);sampleText.add(row);
        }
        root.addView(sample,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));

        LinearLayout controls=column();controls.setBackground(Paper.fill(Paper.CARD,dp(24)));controls.setElevation(dp(8));
        status=Paper.sans(this,getString(R.string.wallpaper_choose_prompt),14,Paper.MUTED,false);controls.addView(status);
        veilLabel=Paper.label(this,"Paper veil",Paper.MUTED);veilLabel.setPadding(0,dp(14),0,0);controls.addView(veilLabel);
        veil=new SeekBar(this);veil.setMax(95);
        veil.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar,int value,boolean user) {if(user && !clearing) preview.preview(shown(),value);}
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        controls.addView(veil,new LinearLayout.LayoutParams(-1,dp(44)));
        LinearLayout buttons=row();
        choose=pill(getString(R.string.wallpaper_choose),false,this::chooseImage);
        plain=pill("Plain paper",false,()->{clearing=true;image=null;preview.previewPlain();retone();setBusy(false);status.setText("Plain paper, no photo.");});
        apply=pill(getString(R.string.wallpaper_apply),true,this::save);
        buttons.addView(choose,weight(0));buttons.addView(plain,weight(8));buttons.addView(apply,weight(8));
        controls.addView(buttons,new LinearLayout.LayoutParams(-1,dp(48)));
        TextView cancel=Paper.sans(this,getString(android.R.string.cancel),15,Paper.INK,false);cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(v->{if(!saving) finish();});
        controls.addView(cancel,new LinearLayout.LayoutParams(-1,dp(44)));
        FrameLayout.LayoutParams sheet=new FrameLayout.LayoutParams(Math.min(dp(560),getResources().getDisplayMetrics().widthPixels),-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        root.addView(controls,sheet);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            android.graphics.Insets safe=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());
            sample.setPadding(dp(28)+safe.left,dp(24)+safe.top,dp(28)+safe.right,0);
            controls.setPadding(dp(20),dp(18),dp(20),dp(8));
            sheet.setMargins(dp(12)+safe.left,0,dp(12)+safe.right,dp(12)+safe.bottom);controls.setLayoutParams(sheet);
            return insets;
        });
        setContentView(root);
        setBusy(false);retone();
        if(state!=null && state.getString("image")!=null) load(Uri.parse(state.getString("image")));
    }

    private void chooseImage() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),PICK_IMAGE);
        } catch(android.content.ActivityNotFoundException error) {
            Toast.makeText(this,R.string.wallpaper_no_chooser,Toast.LENGTH_LONG).show();
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==PICK_IMAGE && result==RESULT_OK && data!=null && data.getData()!=null) load(data.getData());
    }
    private void load(Uri uri) {
        selected=uri;image=null;clearing=false;
        int request=++generation;setBusy(true);status.setText(R.string.wallpaper_loading);
        WallpaperStore.read(this,uri,bitmap->{
            if(isDestroyed() || request!=generation) return;
            image=bitmap;retone();preview.preview(bitmap,veil.getProgress());setBusy(false);
            status.setText(bitmap==null ? R.string.wallpaper_unreadable : R.string.wallpaper_preview_help);
        });
    }
    /** Saves the veil, and the photo when one was picked or Plain paper was chosen; otherwise keeps the current photo. */
    private void save() {
        HomeAppearance.prefs(this).edit().putInt(dark() ? PaperBackdrop.DIM : PaperBackdrop.VEIL,veil.getProgress()).apply();
        if(image==null && !clearing) {finish();return;}
        saving=true;setBusy(true);status.setText(R.string.wallpaper_saving);
        WallpaperStore.apply(this,image,saved->{
            if(isDestroyed()) return;
            if(saved) {Toast.makeText(this,image==null ? "Plain paper restored" : getString(R.string.wallpaper_applied),Toast.LENGTH_SHORT).show();finish();}
            else {saving=false;setBusy(false);status.setText(R.string.wallpaper_save_failed);}
        });
    }
    /** The picture the slider acts on: the one just picked, else the saved one. */
    private Bitmap shown() {return image!=null ? image : clearing ? null : WallpaperStore.current();}
    private boolean dark() {return WallpaperTone.darkImage(shown());}
    /** Matches the slider and the sample text to the picture: dim and light text for a dark one, veil and ink otherwise. */
    private void retone() {
        boolean dark=dark();
        veilLabel.setText(dark ? "DIM THE PICTURE" : "PAPER VEIL");
        veil.setContentDescription(dark ? "How much the picture is dimmed" : "Paper veil strength");
        veil.setProgress(dark ? PaperBackdrop.dim(this) : PaperBackdrop.veil(this));
        for(TextView text:sampleText) text.setTextColor(dark ? 0xFFFFF8EE : Paper.INK);
    }
    private void setBusy(boolean value) {
        for(TextView button:new TextView[]{choose,plain,apply}) {button.setEnabled(!value);button.setAlpha(value ? .4f : 1f);}
        veil.setEnabled(!value);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        if(selected!=null) state.putString("image",selected.toString());super.onSaveInstanceState(state);
    }
    @Override public void onBackPressed() {if(!saving) super.onBackPressed();}

    private TextView pill(String title,boolean filled,Runnable action) {
        TextView button=Paper.sans(this,title,14,filled ? Paper.PAPER : Paper.INK,true);button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);button.setPadding(dp(8),0,dp(8),0);
        button.setBackground(Paper.pressable(filled ? Paper.fill(Paper.INK,dp(24)) : Paper.outline(Paper.INK,dp(1),dp(24)),dp(24)));
        button.setOnClickListener(v->action.run());return button;
    }
    private LinearLayout.LayoutParams weight(int leftMargin) {
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-1,1);params.leftMargin=dp(leftMargin);return params;
    }
    private LinearLayout column() {LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);return view;}
    private LinearLayout row() {LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.HORIZONTAL);return view;}
    private int dp(int value) {return Math.round(value*getResources().getDisplayMetrics().density);}
}
