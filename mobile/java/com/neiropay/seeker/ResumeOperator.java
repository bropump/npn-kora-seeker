package com.neiropay.seeker;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.*;

public final class ResumeOperator extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        boolean resume=Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction());
        if(!resume || !OperatorService.sessionFile(context).exists())return;
        if(userStopped(context)){
            OperatorService.forget(context);
            return;
        }
        context.startForegroundService(new Intent(context,OperatorService.class));
    }

    static boolean userStopped(Context context){
        long since=OperatorService.sessionFile(context).lastModified();
        for(ApplicationExitInfo exit:context.getSystemService(ActivityManager.class)
                .getHistoricalProcessExitReasons(context.getPackageName(),0,16)){
            if(exit.getTimestamp()<since)break;
            if(exit.getReason()==ApplicationExitInfo.REASON_USER_REQUESTED
               && (context.getPackageName()+":operator").equals(exit.getProcessName()))return true;
        }
        return false;
    }
}
