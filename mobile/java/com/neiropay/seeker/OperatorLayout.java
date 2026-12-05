package com.neiropay.seeker;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;

/** Native layout and navigation for the handset control panel. */
final class OperatorLayout {
    static final int PAPER=0xfff8faf5, INK=0xff152820, SUB=0xff466052, PINE=0xff174435, LIME=0xffc7fa9a, BORDER=0xffd5dfd3, WHITE=0xffffffff;
    final Activity a;
    final LinearLayout root;
    final OperatorNavigation navigation;
    final FrameLayout content;
    final LinearLayout[] pages=new LinearLayout[3];
    final ScrollView[] scrolls=new ScrollView[3];
    final TextView message;
    int tab;
    int d(int v){return Math.round(v*a.getResources().getDisplayMetrics().density);}
    OperatorLayout(Activity activity){
        a=activity;a.getWindow().setStatusBarColor(PAPER);a.getWindow().setNavigationBarColor(WHITE);
        a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        root=stack();root.setFocusableInTouchMode(true);root.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);root.requestFocus();root.setBackgroundColor(PAPER);a.setContentView(root);
        
        LinearLayout brand=row();brand.setPadding(d(20),d(12),d(20),d(12));root.addView(brand);
        ImageView logo=new ImageView(a);logo.setImageResource(a.getApplicationInfo().icon);brand.addView(logo,d(42),d(42));
        LinearLayout wordmark=stack();wordmark.setPadding(d(10),0,0,0);brand.addView(wordmark,new LinearLayout.LayoutParams(0,-2,1));
        wordmark.addView(text("NPN Kora",21,INK,true));wordmark.addView(text("Neiro Payment Network",12,SUB,false));
        TextView net=text("Solana mainnet",12,PINE,true);net.setPadding(d(11),d(6),d(11),d(6));net.setBackground(shape(0xffe6efdf,18,0));brand.addView(net);
        content=new FrameLayout(a);root.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        for(int i=0;i<3;i++){ScrollView sc=new ScrollView(a);sc.setFillViewport(false);sc.setVerticalScrollBarEnabled(false);
            LinearLayout p=stack();p.setPadding(d(20),d(12),d(20),d(24));sc.addView(p);content.addView(sc);pages[i]=p;scrolls[i]=sc;}
        message=text("",14,WHITE,false);message.setPadding(d(16),d(10),d(16),d(10));message.setBackgroundColor(PINE);
        message.setTextIsSelectable(true);message.setVisibility(View.GONE);root.addView(message);
        View divider=new View(a);divider.setBackgroundColor(BORDER);root.addView(divider,-1,d(1));
        navigation=new OperatorNavigation(a,this::select);root.addView(navigation.getView());
        root.setOnApplyWindowInsetsListener((v,i)->{
            boolean typing=i.isVisible(WindowInsets.Type.ime());
            Insets bars=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.ime());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);navigation.getView().setVisibility(typing?View.GONE:View.VISIBLE);return i;
        });
        select(0);
    }
    void select(int selected){
        root.requestFocus();
        android.view.inputmethod.InputMethodManager ime=a.getSystemService(android.view.inputmethod.InputMethodManager.class);
        if(ime!=null && root.getWindowToken()!=null)ime.hideSoftInputFromWindow(root.getWindowToken(),0);
        tab=selected;navigation.select(selected);
        for(int i=0;i<3;i++)scrolls[i].setVisibility(i==selected?View.VISIBLE:View.GONE);
        message.setVisibility(View.GONE);}
    LinearLayout stack(){LinearLayout l=new LinearLayout(a);l.setOrientation(1);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(a);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    GradientDrawable shape(int color,int radius,int border){GradientDrawable s=new GradientDrawable();s.setColor(color);s.setCornerRadius(d(radius));if(border!=0)s.setStroke(d(1),border);return s;}
    TextView text(String t,int size,int color,boolean bold){TextView v=new TextView(a);v.setText(t);v.setTextSize(size);v.setTextColor(color);v.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));v.setIncludeFontPadding(false);return v;}
    TextView label(LinearLayout parent,String t,int size,int color,boolean bold){TextView v=text(t,size,color,bold);v.setPadding(0,d(5),0,d(5));parent.addView(v);return v;}
    void title(int page,String name){TextView h=label(pages[page],name,32,INK,true);h.setPadding(0,0,0,d(12));}
    LinearLayout card(int page,boolean dark){LinearLayout c=stack();c.setTag(dark);c.setPadding(d(16),d(13),d(16),d(14));c.setBackground(shape(dark?PINE:WHITE,20,dark?0:BORDER));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=d(12);pages[page].addView(c,lp);return c;}
    LinearLayout actionRow(LinearLayout parent){
        LinearLayout row=row();
        android.content.res.Configuration config=a.getResources().getConfiguration();
        if(config.fontScale>1.3f || config.screenWidthDp<320)row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=d(8);parent.addView(row,lp);return row;
    }
    Button rowButton(LinearLayout row,String title,boolean filled,float weight,Runnable action){
        com.google.android.material.button.MaterialButton b=materialButton(title,filled);
        b.setMinWidth(0);b.setPadding(d(8),0,d(8),0);
        boolean stacked=row.getOrientation()==LinearLayout.VERTICAL;
        LinearLayout.LayoutParams lp=stacked?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,weight);
        if(row.getChildCount()>0){if(stacked)lp.topMargin=d(4);else lp.setMarginStart(d(8));}
        row.addView(b,lp);b.setOnClickListener(v->action.run());return b;
    }
    private com.google.android.material.button.MaterialButton materialButton(String title,boolean filled){
        int style=filled?com.google.android.material.R.attr.materialButtonStyle:com.google.android.material.R.attr.materialButtonOutlinedStyle;
        com.google.android.material.button.MaterialButton b=new com.google.android.material.button.MaterialButton(a,null,style);
        b.setText(title);b.setAllCaps(false);b.setMinHeight(d(48));
        if(title.startsWith("Copy ")){b.setIconResource(R.drawable.ms_content_copy);b.setIconGravity(com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START);}
        return b;
    }
    Button action(LinearLayout parent,String title,boolean primary,Runnable onClick){
        com.google.android.material.button.MaterialButton b=materialButton(title,primary);
        if(primary && Boolean.TRUE.equals(parent.getTag())){
            b.setBackgroundTintList(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{BORDER,LIME}));
            b.setTextColor(INK);
        }else if(Boolean.TRUE.equals(parent.getTag())){
            b.setStrokeColor(ColorStateList.valueOf(0xffa7c7b7));b.setTextColor(WHITE);
        }
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=d(primary?8:2);
        parent.addView(b,lp);b.setOnClickListener(v->onClick.run());return b;
    }
    Button leaveAction(LinearLayout parent,Runnable onClick){
        com.google.android.material.button.MaterialButton b=(com.google.android.material.button.MaterialButton)action(parent,"Leave network",false,onClick);
        int color=com.google.android.material.color.MaterialColors.getColor(b,androidx.appcompat.R.attr.colorError);
        b.setTextColor(color);b.setStrokeColor(ColorStateList.valueOf(color));return b;
    }
    EditText input(LinearLayout parent,String name,String value,boolean password){
        com.google.android.material.textfield.TextInputLayout field=new com.google.android.material.textfield.TextInputLayout(a,null,com.google.android.material.R.attr.textInputOutlinedStyle);
        field.setHint(name);LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-1,-2);size.topMargin=d(10);parent.addView(field,size);
        com.google.android.material.textfield.TextInputEditText input=new com.google.android.material.textfield.TextInputEditText(field.getContext());
        input.setSingleLine(true);input.setInputType(password?129:1);input.setText(value);field.addView(input);return input;
    }
    void note(String text){message.setText(text);message.setVisibility(text==null||text.isEmpty()?View.GONE:View.VISIBLE);}
}
