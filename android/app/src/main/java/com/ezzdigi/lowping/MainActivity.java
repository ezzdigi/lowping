package com.ezzdigi.lowping;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(android.os.Bundle savedInstanceState) {
        registerPlugin(InstalledGamesPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
