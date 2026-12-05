package com.neiropay.seeker;

import android.content.SharedPreferences;
import android.view.View;
import android.widget.*;
import java.math.BigDecimal;

final class PriceForm {
    final String[] modes={"margin","fixed","free"};
    final ChoiceRow choices;
    final LinearLayout panel,marginPanel,fixedPanel;
    final EditText margin,fee;
    final CheckBox strict;
    final TextView explanation;
    final OperatorLayout ui;
    String mode;
    PriceForm(OperatorLayout ui,LinearLayout parent,SharedPreferences prefs){
        this.ui=ui;panel=ui.stack();parent.addView(panel);choices=new ChoiceRow(ui.a,new String[]{"Margin","Fixed","Free"},0,index->choose(modes[index]));
        panel.addView(choices.getView());
        explanation=ui.label(panel,"",14,OperatorLayout.SUB,false);
        marginPanel=ui.stack();panel.addView(marginPanel);
        margin=ui.input(marginPanel,"Markup on network cost (%)",prefs.getString("margin","50"),false);margin.setInputType(8194);
        fixedPanel=ui.stack();panel.addView(fixedPanel);
        fee=ui.input(fixedPanel,"Customer fee (NEIRO)",prefs.getString("fixedNeiro","1"),false);fee.setInputType(8194);
        strict=new com.google.android.material.checkbox.MaterialCheckBox(ui.a);strict.setText("Skip if the fee won’t cover my cost");strict.setChecked(prefs.getBoolean("strictFee",true));fixedPanel.addView(strict);
        choose(prefs.getString("priceMode","margin"));
    }
    void choose(String selected){
        mode="fixed".equals(selected)||"free".equals(selected)?selected:"margin";
        choices.select(java.util.Arrays.asList(modes).indexOf(mode));
        marginPanel.setVisibility(mode.equals("margin")?View.VISIBLE:View.GONE);fixedPanel.setVisibility(mode.equals("fixed")?View.VISIBLE:View.GONE);
        explanation.setText(mode.equals("free")?"Customers pay nothing. Your operator covers eligible transactions from its SOL balance.":mode.equals("fixed")?"Customers pay the same NEIRO amount for each eligible transaction.":"Customers pay the network cost plus your markup, in NEIRO.");
    }
    String toml(){
        String head="type = \""+mode+"\"";
        if(mode.equals("free"))return head;
        if(mode.equals("fixed")){
            long raw=units(fee.getText().toString(),6,"Enter a positive NEIRO fee with up to six decimal places.");
            return head+"\namount = "+raw+"\ntoken = \""+Chain.NEIRO+"\"\nstrict = "+strict.isChecked();
        }
        BigDecimal value;
        try{value=new BigDecimal(margin.getText().toString().trim());if(value.signum()<0 || !Double.isFinite(value.doubleValue()))throw new NumberFormatException();}
        catch(NumberFormatException e){throw new IllegalArgumentException("Enter a nonnegative markup percentage.");}
        return head+"\nmargin = "+value.movePointLeft(2).stripTrailingZeros().toPlainString();
    }
    static long units(String input,int decimals,String error){
        try{long n=new BigDecimal(input.trim()).movePointRight(decimals).longValueExact();if(n>0)return n;}catch(ArithmeticException|NumberFormatException ignored){}
        throw new IllegalArgumentException(error);
    }
    void save(SharedPreferences.Editor editor){editor.putString("priceMode",mode).putString("margin",margin.getText().toString()).putString("fixedNeiro",fee.getText().toString()).putBoolean("strictFee",strict.isChecked());}
}
