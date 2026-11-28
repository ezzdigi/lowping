package com.ezzdigi.lowping;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.system.OsConstants;
import android.util.Log;

import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.nekohasekai.libbox.BridgeOptions;
import io.nekohasekai.libbox.BridgeSession;
import io.nekohasekai.libbox.CommandServer;
import io.nekohasekai.libbox.CommandServerHandler;
import io.nekohasekai.libbox.ConnectionOwner;
import io.nekohasekai.libbox.ExchangeContext;
import io.nekohasekai.libbox.InterfaceUpdateListener;
import io.nekohasekai.libbox.Libbox;
import io.nekohasekai.libbox.LocalDNSTransport;
import io.nekohasekai.libbox.NeighborUpdateListener;
import io.nekohasekai.libbox.NetworkInterface;
import io.nekohasekai.libbox.NetworkInterfaceIterator;
import io.nekohasekai.libbox.Notification;
import io.nekohasekai.libbox.OverrideOptions;
import io.nekohasekai.libbox.PlatformInterface;
import io.nekohasekai.libbox.PlatformUser;
import io.nekohasekai.libbox.RoutePrefix;
import io.nekohasekai.libbox.RoutePrefixIterator;
import io.nekohasekai.libbox.SetupOptions;
import io.nekohasekai.libbox.ShellSession;
import io.nekohasekai.libbox.StringIterator;
import io.nekohasekai.libbox.SystemProxyStatus;
import io.nekohasekai.libbox.TunOptions;
import io.nekohasekai.libbox.WIFIState;

/**
 * VPN واقعی LowPing: sing-box (libbox) را اجرا می‌کند و TUN را فقط برای
 * بازی‌های انتخاب‌شده (include_package) باز می‌کند.
 *
 * نکته: همهٔ متدهای PlatformInterface عمداً بدون «throws» نوشته شده‌اند؛
 * برای خطا از استثنای unchecked استفاده می‌شود و libbox آن را به خطای Go تبدیل می‌کند.
 */
public class LowPingVpnService extends VpnService implements PlatformInterface, CommandServerHandler {

    public static final String ACTION_START = "com.ezzdigi.lowping.vpn.START";
    public static final String ACTION_STOP = "com.ezzdigi.lowping.vpn.STOP";
    public static final String EXTRA_CONFIG = "config";

    private static final String TAG = "LowPingVpn";
    private static final String CHANNEL_ID = "lowping_vpn";
    private static final int NOTIF_ID = 1001;

    /* ───── وضعیت مشترک با پلاگین ───── */
    public interface StateListener { void onState(String state, String error); }

    private static volatile String sState = "idle";
    private static volatile String sError = "";
    private static volatile StateListener sListener;
    private static boolean sSetupDone = false;

    public static String getState() { return sState; }
    public static String getError() { return sError; }
    public static void setListener(StateListener l) { sListener = l; }

    private static void publish(String state, String error) {
        sState = state;
        sError = error == null ? "" : error;
        StateListener l = sListener;
        if (l != null) {
            try { l.onState(sState, sError); } catch (Throwable ignored) { }
        }
    }

    /* ───── اعضا ───── */
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private CommandServer commandServer;
    private ParcelFileDescriptor tunPfd;
    private String lastConfig;
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback netCallback;

    @Override
    public void onCreate() {
        super.onCreate();
        cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            executor.execute(this::stopCore);
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            final String config = intent.getStringExtra(EXTRA_CONFIG);
            goForeground();
            executor.execute(() -> startCore(config));
            return START_NOT_STICKY;
        }
        stopSelf();
        return START_NOT_STICKY;
    }

    @Override
    public void onRevoke() {
        executor.execute(this::stopCore);
    }

    @Override
    public void onDestroy() {
        try { closeCore(); } catch (Throwable ignored) { }
        executor.shutdownNow();
        super.onDestroy();
    }

    /* ───── چرخهٔ هسته ───── */
    private void goForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "LowPing VPN", NotificationManager.IMPORTANCE_LOW));
        }
        android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new android.app.Notification.Builder(this, CHANNEL_ID)
                : new android.app.Notification.Builder(this);
        android.app.Notification n = b
                .setContentTitle("LowPing")
                .setContentText("اتصال گیمینگ فعال است")
                .setSmallIcon(getApplicationInfo().icon)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void setupLibbox() {
        synchronized (LowPingVpnService.class) {
            if (sSetupDone) return;
            File base = getFilesDir();
            File work = new File(base, "work");
            //noinspection ResultOfMethodCallIgnored
            work.mkdirs();
            SetupOptions o = new SetupOptions();
            o.setBasePath(base.getAbsolutePath());
            o.setWorkingPath(work.getAbsolutePath());
            o.setTempPath(getCacheDir().getAbsolutePath());
            o.setLogMaxLines(500L);
            try {
                Libbox.setup(o);
                sSetupDone = true;
            } catch (Exception e) {
                throw new IllegalStateException("Libbox setup failed", e);
            }
        }
    }

    private void startCore(String config) {
        publish("connecting", "");
        try {
            if (config == null || config.isEmpty()) throw new IllegalArgumentException("empty config");
            closeCore();
            setupLibbox();
            Libbox.checkConfig(config);
            lastConfig = config;
            commandServer = Libbox.newCommandServer(this, this);
            commandServer.start();
            commandServer.startOrReloadService(config, new OverrideOptions());
            publish("connected", "");
        } catch (Throwable t) {
            Log.e(TAG, "start failed", t);
            String msg = t.getMessage() != null ? t.getMessage() : t.toString();
            closeCore();
            publish("error", msg);
            stopForeground(true);
            stopSelf();
        }
    }

    private void stopCore() {
        publish("disconnecting", "");
        closeCore();
        stopForeground(true);
        stopSelf();
        publish("idle", "");
    }

    private void closeCore() {
        CommandServer s = commandServer;
        commandServer = null;
        if (s != null) {
            try { s.closeService(); } catch (Throwable t) { Log.w(TAG, "closeService", t); }
            try { s.close(); } catch (Throwable t) { Log.w(TAG, "close", t); }
        }
        closeTun();
    }

    private void closeTun() {
        ParcelFileDescriptor p = tunPfd;
        tunPfd = null;
        if (p != null) {
            try { p.close(); } catch (Throwable ignored) { }
        }
    }

    /* ═════════════ CommandServerHandler ═════════════ */
    @Override public int connectSSHAgent() { throw new UnsupportedOperationException("ssh agent"); }

    @Override public SystemProxyStatus getSystemProxyStatus() {
        SystemProxyStatus s = new SystemProxyStatus();
        s.setAvailable(false);
        s.setEnabled(false);
        return s;
    }

    @Override public void serviceReload() {
        final String cfg = lastConfig;
        if (cfg != null) executor.execute(() -> startCore(cfg));
    }

    @Override public void serviceStop() { executor.execute(this::stopCore); }
    @Override public void setSystemProxyEnabled(boolean enabled) { }
    @Override public void triggerNativeCrash() { }
    @Override public void writeDebugMessage(String message) { Log.d(TAG, message); }

    /* ═════════════ PlatformInterface ═════════════ */
    @Override
    public int openTun(TunOptions options) {
        if (VpnService.prepare(this) != null) {
            throw new IllegalStateException("android: missing vpn permission");
        }
        Builder b = new Builder()
                .setSession("LowPing")
                .setMtu(options.getMTU());
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false);

        for (RoutePrefixIterator it = options.getInet4Address(); it.hasNext(); ) {
            RoutePrefix p = it.next();
            b.addAddress(p.address(), p.prefix());
        }
        for (RoutePrefixIterator it = options.getInet6Address(); it.hasNext(); ) {
            RoutePrefix p = it.next();
            b.addAddress(p.address(), p.prefix());
        }

        if (options.getAutoRoute()) {
            try {
                for (StringIterator it = options.getDNSServerAddress(); it.hasNext(); ) {
                    b.addDnsServer(it.next());
                }
            } catch (Exception e) {
                throw new IllegalStateException("Failed to read DNS server addresses", e);
            }
            boolean v4Route = false;
            for (RoutePrefixIterator it = options.getInet4RouteAddress(); it.hasNext(); ) {
                RoutePrefix p = it.next();
                b.addRoute(p.address(), p.prefix());
                v4Route = true;
            }
            if (!v4Route && options.getInet4Address().hasNext()) b.addRoute("0.0.0.0", 0);

            boolean v6Route = false;
            for (RoutePrefixIterator it = options.getInet6RouteAddress(); it.hasNext(); ) {
                RoutePrefix p = it.next();
                b.addRoute(p.address(), p.prefix());
                v6Route = true;
            }
            if (!v6Route && options.getInet6Address().hasNext()) b.addRoute("::", 0);

            if (Build.VERSION.SDK_INT >= 33) {
                for (RoutePrefixIterator it = options.getInet4RouteExcludeAddress(); it.hasNext(); ) {
                    excludeRoute(b, it.next());
                }
                for (RoutePrefixIterator it = options.getInet6RouteExcludeAddress(); it.hasNext(); ) {
                    excludeRoute(b, it.next());
                }
            }

            // فقط بازی‌ها: اگر هیچ بازی معتبری نباشد، تونل باز نمی‌شود
            // (وگرنه کل گوشی از VPN رد می‌شد).
            boolean anyAllowed = false;
            for (StringIterator it = options.getIncludePackage(); it.hasNext(); ) {
                String pkg = it.next();
                try {
                    b.addAllowedApplication(pkg);
                    anyAllowed = true;
                } catch (PackageManager.NameNotFoundException e) {
                    Log.w(TAG, "game not installed: " + pkg);
                }
            }
            if (!anyAllowed) {
                throw new IllegalStateException("android: no installed game selected (games-only mode)");
            }
            for (StringIterator it = options.getExcludePackage(); it.hasNext(); ) {
                try { b.addDisallowedApplication(it.next()); } catch (PackageManager.NameNotFoundException ignored) { }
            }
        }

        ParcelFileDescriptor pfd = b.establish();
        if (pfd == null) {
            throw new IllegalStateException("android: the application is not prepared or is revoked");
        }
        closeTun();
        tunPfd = pfd;
        return pfd.getFd();
    }

    private static void excludeRoute(Builder b, RoutePrefix p) {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                b.excludeRoute(new IpPrefix(InetAddress.getByName(p.address()), p.prefix()));
            } catch (Exception e) {
                Log.w(TAG, "excludeRoute", e);
            }
        }
    }

    @Override
    public void autoDetectInterfaceControl(int fd) {
        if (!protect(fd)) throw new IllegalStateException("android: protect(fd) failed");
    }

    @Override public boolean usePlatformAutoDetectInterfaceControl() { return true; }
    @Override public boolean useProcFS() { return Build.VERSION.SDK_INT < 29; }
    @Override public boolean includeAllNetworks() { return false; }
    @Override public boolean underNetworkExtension() { return false; }
    @Override public boolean usePlatformBridge() { return false; }
    @Override public boolean usePlatformShell() { return false; }

    @Override public void checkPlatformShell() { }
    @Override public void clearDNSCache() { }
    @Override public void registerMyInterface(String name) { }
    @Override public void sendNotification(Notification notification) { }
    @Override public void cancelNotification(String identifier, int typeID) { }
    @Override public String tailscaleHostname() { return "lowping"; }
    @Override public String lookupSFTPServer() { return ""; }
    @Override public String readSystemSSHHostKey() { return ""; }
    @Override public WIFIState readWIFIState() { return null; }

    @Override public BridgeSession createBridge(BridgeOptions options) {
        throw new UnsupportedOperationException("bridge");
    }

    @Override public PlatformUser lookupUser(String name) {
        throw new UnsupportedOperationException("lookupUser");
    }

    @Override
    public ShellSession openShellSession(PlatformUser user, String shell, StringIterator args,
                                         String dir, int cols, int rows) {
        throw new UnsupportedOperationException("shell");
    }

    @Override public void startNeighborMonitor(NeighborUpdateListener listener) { }
    @Override public void closeNeighborMonitor(NeighborUpdateListener listener) { }

    /* ───── مانیتور شبکهٔ پیش‌فرض ───── */
    private Network pickUnderlying() {
        Network best = null;
        int bestScore = -1;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c == null) continue;
            if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            int score = 0;
            if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) score += 10;
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) score += 3;
            else if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) score += 2;
            else if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) score += 1;
            if (score > bestScore) { bestScore = score; best = n; }
        }
        return best;
    }

    private static int indexOf(String name) {
        try {
            java.net.NetworkInterface ni = java.net.NetworkInterface.getByName(name);
            return ni != null ? ni.getIndex() : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private void pushDefault(InterfaceUpdateListener l) {
        Network n = pickUnderlying();
        if (n == null) {
            l.updateDefaultInterface("", -1, false, false);
            return;
        }
        LinkProperties lp = cm.getLinkProperties(n);
        NetworkCapabilities c = cm.getNetworkCapabilities(n);
        String name = lp != null ? lp.getInterfaceName() : null;
        if (name == null) {
            l.updateDefaultInterface("", -1, false, false);
            return;
        }
        boolean expensive = c != null && !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        l.updateDefaultInterface(name, indexOf(name), expensive, false);
    }

    @Override
    public void startDefaultInterfaceMonitor(final InterfaceUpdateListener listener) {
        closeDefaultInterfaceMonitor(listener);
        NetworkRequest req = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build();
        netCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) { pushDefault(listener); }
            @Override public void onLost(Network network) { pushDefault(listener); }
            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) { pushDefault(listener); }
            @Override public void onLinkPropertiesChanged(Network network, LinkProperties lp) { pushDefault(listener); }
        };
        cm.registerNetworkCallback(req, netCallback);
        pushDefault(listener);
    }

    @Override
    public void closeDefaultInterfaceMonitor(InterfaceUpdateListener listener) {
        ConnectivityManager.NetworkCallback cb = netCallback;
        netCallback = null;
        if (cb != null) {
            try { cm.unregisterNetworkCallback(cb); } catch (Throwable ignored) { }
        }
    }

    @Override
    public NetworkInterfaceIterator getInterfaces() {
        List<NetworkInterface> list = new ArrayList<>();
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            LinkProperties lp = cm.getLinkProperties(n);
            if (c == null || lp == null || lp.getInterfaceName() == null) continue;
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;

            NetworkInterface ni = new NetworkInterface();
            String name = lp.getInterfaceName();
            ni.setName(name);
            ni.setIndex(indexOf(name));
            int mtu = Build.VERSION.SDK_INT >= 29 ? lp.getMtu() : 0;
            ni.setMTU(mtu > 0 ? mtu : 1500);
            ni.setMetered(!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) ni.setType(Libbox.InterfaceTypeWIFI);
            else if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) ni.setType(Libbox.InterfaceTypeCellular);
            else if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) ni.setType(Libbox.InterfaceTypeEthernet);
            else ni.setType(Libbox.InterfaceTypeOther);
            ni.setFlags(OsConstants.IFF_UP | OsConstants.IFF_RUNNING | OsConstants.IFF_BROADCAST | OsConstants.IFF_MULTICAST);

            List<String> addrs = new ArrayList<>();
            for (LinkAddress la : lp.getLinkAddresses()) {
                addrs.add(la.getAddress().getHostAddress() + "/" + la.getPrefixLength());
            }
            ni.setAddresses(new ListStringIterator(addrs));
            List<String> dns = new ArrayList<>();
            for (InetAddress d : lp.getDnsServers()) dns.add(d.getHostAddress());
            ni.setDNSServer(new ListStringIterator(dns));
            ni.setGateway(new ListStringIterator(new ArrayList<String>()));
            list.add(ni);
        }
        return new ListInterfaceIterator(list);
    }

    @Override
    public ConnectionOwner findConnectionOwner(int ipProtocol, String sourceAddress, int sourcePort,
                                               String destinationAddress, int destinationPort) {
        if (Build.VERSION.SDK_INT < 29) throw new UnsupportedOperationException("findConnectionOwner");
        try {
            int uid = cm.getConnectionOwnerUid(ipProtocol,
                    new InetSocketAddress(InetAddress.getByName(sourceAddress), sourcePort),
                    new InetSocketAddress(InetAddress.getByName(destinationAddress), destinationPort));
            if (uid < 0) throw new IllegalStateException("android: connection owner not found");
            String[] pkgs = getPackageManager().getPackagesForUid(uid);
            ConnectionOwner o = new ConnectionOwner();
            o.setUserId(uid);
            List<String> l = new ArrayList<>();
            if (pkgs != null) for (String p : pkgs) l.add(p);
            o.setAndroidPackageNames(new ListStringIterator(l));
            return o;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("android: findConnectionOwner: " + e.getMessage());
        }
    }

    /* ───── DNS محلی (در کانفیگ فعلی استفاده نمی‌شود، ولی null نباشد) ───── */
    @Override
    public LocalDNSTransport localDNSTransport() {
        return new LocalDNSTransport() {
            @Override public boolean raw() { return false; }

            @Override
            public void lookup(ExchangeContext ctx, String network, String domain) {
                try {
                    Network n = pickUnderlying();
                    InetAddress[] all = n != null ? n.getAllByName(domain) : InetAddress.getAllByName(domain);
                    StringBuilder sb = new StringBuilder();
                    for (InetAddress a : all) {
                        boolean v6 = a.getAddress().length == 16;
                        if ("ip4".equals(network) && v6) continue;
                        if ("ip6".equals(network) && !v6) continue;
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(a.getHostAddress());
                    }
                    if (sb.length() == 0) ctx.errorCode(3);
                    else ctx.success(sb.toString());
                } catch (java.net.UnknownHostException e) {
                    ctx.errorCode(3);
                } catch (Throwable t) {
                    ctx.errorCode(2);
                }
            }

            @Override public void exchange(ExchangeContext ctx, byte[] message) { ctx.errorCode(4); }
        };
    }

    /* ───── iteratorها ───── */
    static final class ListStringIterator implements StringIterator {
        private final List<String> items;
        private int pos = 0;
        ListStringIterator(List<String> items) { this.items = items; }
        @Override public boolean hasNext() { return pos < items.size(); }
        @Override public int len() { return items.size(); }
        @Override public String next() { return items.get(pos++); }
    }

    static final class ListInterfaceIterator implements NetworkInterfaceIterator {
        private final List<NetworkInterface> items;
        private int pos = 0;
        ListInterfaceIterator(List<NetworkInterface> items) { this.items = items; }
        @Override public boolean hasNext() { return pos < items.size(); }
        @Override public NetworkInterface next() { return items.get(pos++); }
    }
}
