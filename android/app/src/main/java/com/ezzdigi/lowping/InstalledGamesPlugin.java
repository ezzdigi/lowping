package com.ezzdigi.lowping;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.JSObject;
import com.getcapacitor.JSArray;
import java.util.LinkedHashMap;
import java.util.Map;

@CapacitorPlugin(name = "InstalledGames")
public class InstalledGamesPlugin extends Plugin {
    @PluginMethod
    public void listGames(PluginCall call) {
        PackageManager pm = getContext().getPackageManager();
        JSArray result = new JSArray();
        Map<String, ApplicationInfo> games = new LinkedHashMap<>();
        try {
            for (ApplicationInfo app : pm.getInstalledApplications(0)) {
                if ((app.flags & ApplicationInfo.FLAG_IS_GAME) != 0) games.put(app.packageName, app);
            }
            Intent gameIntent = new Intent(Intent.ACTION_MAIN);
            gameIntent.addCategory("android.intent.category.GAME");
            for (ResolveInfo ri : pm.queryIntentActivities(gameIntent, 0)) {
                if (ri.activityInfo != null && ri.activityInfo.applicationInfo != null) {
                    ApplicationInfo app = ri.activityInfo.applicationInfo;
                    games.put(app.packageName, app);
                }
            }
            for (ApplicationInfo app : games.values()) {
                JSObject item = new JSObject();
                item.put("packageName", app.packageName);
                item.put("name", pm.getApplicationLabel(app).toString());
                result.put(item);
            }
            JSObject payload = new JSObject();
            payload.put("games", result);
            call.resolve(payload);
        } catch (Exception e) {
            call.reject("Unable to scan installed games: " + e.getMessage(), e);
        }
    }
}