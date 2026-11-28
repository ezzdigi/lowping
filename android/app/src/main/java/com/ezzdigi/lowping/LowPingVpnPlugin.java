package com.ezzdigi.lowping;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;

import androidx.activity.result.ActivityResult;
import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

/** پل جاوااسکریپت ⇄ LowPingVpnService */
@CapacitorPlugin(name = "LowPingVpn")
public class LowPingVpnPlugin extends Plugin {

    @Override
    public void load() {
        LowPingVpnService.setListener((state, error) -> notifyListeners("vpnState", status(state, error)));
    }

    @Override
    protected void handleOnDestroy() {
        LowPingVpnService.setListener(null);
    }

    private static JSObject status(String state, String error) {
        JSObject o = new JSObject();
        o.put("state", state);
        if (error != null && !error.isEmpty()) o.put("error", error);
        return o;
    }

    @PluginMethod
    public void prepare(PluginCall call) {
        Intent i = VpnService.prepare(getContext());
        if (i == null) {
            JSObject r = new JSObject();
            r.put("granted", true);
            call.resolve(r);
            return;
        }
        startActivityForResult(call, i, "onPrepareResult");
    }

    @ActivityCallback
    private void onPrepareResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        JSObject r = new JSObject();
        r.put("granted", result.getResultCode() == Activity.RESULT_OK);
        call.resolve(r);
    }

    @PluginMethod
    public void start(PluginCall call) {
        String config = call.getString("config");
        if (config == null || config.isEmpty()) {
            call.reject("config is required");
            return;
        }
        if (VpnService.prepare(getContext()) != null) {
            call.reject("VPN permission not granted");
            return;
        }
        Intent i = new Intent(getContext(), LowPingVpnService.class)
                .setAction(LowPingVpnService.ACTION_START)
                .putExtra(LowPingVpnService.EXTRA_CONFIG, config);
        ContextCompat.startForegroundService(getContext(), i);
        call.resolve(status("connecting", ""));
    }

    @PluginMethod
    public void stop(PluginCall call) {
        Intent i = new Intent(getContext(), LowPingVpnService.class)
                .setAction(LowPingVpnService.ACTION_STOP);
        getContext().startService(i);
        call.resolve(status("disconnecting", ""));
    }

    @PluginMethod
    public void status(PluginCall call) {
        call.resolve(status(LowPingVpnService.getState(), LowPingVpnService.getError()));
    }
}
