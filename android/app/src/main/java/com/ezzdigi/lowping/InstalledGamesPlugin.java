package com.ezzdigi.lowping;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.JSObject;
import com.getcapacitor.JSArray;
import java.util.List;

@CapacitorPlugin(name = "InstalledGames")
public class InstalledGamesPlugin extends Plugin {
    @PluginMethod
    public void listGames(PluginCall call) {
        PackageManager pm = getContext().getPackageManager();
        JSArray result = new JSArray();
        try {
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            for (ApplicationInfo app : apps) {
                if ((app.flags & ApplicationInfo.FLAG_IS_GAME) == 0) continue;
                JSObject item = new JSObject();
                item.put("packageName", app.packageName);
                item.put("name", pm.getApplicationLabel(app).toString());
                result.put(item);
            }
            JSObject payload = new JSObject();\n            payload.put("games", result);\n            call.resolve(payload);
        } catch (Exception e) {
            call.reject("Unable to scan installed games", e);
        }
    }
}