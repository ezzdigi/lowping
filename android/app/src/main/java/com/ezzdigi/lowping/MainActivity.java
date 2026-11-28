package com.ezzdigi.lowping;

import android.os.Bundle;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(InstalledGamesPlugin.class);
        registerPlugin(LowPingVpnPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
