package com.dsh.carbridge;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.UriPermission;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 车机端 5 页导航：总览 / 连接 / OBD / 保活 / 设置。
 * 所有页面在同一 Activity 内切换；OBD 适配器连接与轮询由 ObdManager 负责。
 */
public class MainActivity extends Activity {

    private static final int REQ_BT = 2001;
    private static final int REQ_ENABLE = 2002;
    private static final int REQ_NOTIF = 2003;
    private static final int REQ_OBD_BT = 2101;
    private static final int REQ_PICK_UPDATE = 2201;
    private static final int REQ_LOG_DIR = 2301;

    private static final String[] PAGE_TITLES = {"总览", "连接", "OBD", "保活", "设置"};
    private static final String[] PAGE_KICKERS = {
            "CAR BRIDGE // OVERVIEW", "CAR BRIDGE // CONNECTION",
            "CAR BRIDGE // OBD", "CAR BRIDGE // KEEPALIVE",
            "CAR BRIDGE // SETTINGS"
    };
    private static final String[] PAGE_SUBS = {
            "运行状态、双通道与最近数据",
            "手机热点、蓝牙、WiFi 与自动发现",
            "车辆数据、适配器与胎压监测",
            "权限、后台运行与系统白名单",
            "导航源、启动行为与版本信息"
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private int page = 0;

    private final TextView[] navItems = new TextView[5];
    private final LinearLayout[] pages = new LinearLayout[5];
    private TextView headerKicker, headerTitle, headerSub, headerStatus;
    private LinearLayout sidebarStatusWrap;
    private TextView sidebarStatusText, sidebarStatusDetail;
    private ScrollView pageHost;

    // 总览
    private TextView overviewStatus, overviewChannels, overviewPhone, overviewFrame, overviewLight;
    private Button overviewToggle;

    // 连接
    private TextView connPhone, connBt, connWifi;

    // 保活
    private CheckBox autoStartCheck;
    private TextView btState, notifState, batteryState, a11yState;
    private Button btAction, notifAction, batteryAction, a11yAction;

    // 设置
    private RadioGroup navSourceGroup;
    private CheckBox openAutoStartCheck;
    private CheckBox logCheck;
    private Button logFolderButton;
    private TextView logStatus;
    private boolean needLogFolderPick;
    private boolean logEnablePick;
    private Button hudUpdateButton;
    private TextView hudUpdateStatus;

    // OBD
    private BluetoothDevice obdDevice;
    private Button obdDeviceButton, obdConnectButton, obdSaveMax, obdReset;
    private CheckBox obdAutoConnect;
    private EditText obdMaxRpm;
    private TextView obdStatus, obdDrive, obdIntake, obdFuel, obdTpms, obdRaw;
    private float obdRpmMax = 6500f;
    private boolean pendingObdPick, pendingObdConnect;
    private boolean pendingStart, btRequested;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            updateOverview();
            refreshConnection();
            refreshPermissions();
            refreshObdUi();
            updateHeaderStatus();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF04070B);
            getWindow().setNavigationBarColor(0xFF04070B);
        }
        adapter = BluetoothAdapter.getDefaultAdapter();
        obdRpmMax = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getFloat("obdRpmMax", 6500f);
        if (obdRpmMax < 1000f || obdRpmMax > 20000f) obdRpmMax = 6500f;
        ObdStore.rpmMax = obdRpmMax;
        loadObdDevice();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(0xFF04070B);
        root.addView(buildSidebar(), new LinearLayout.LayoutParams(dp(184), LinearLayout.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), 0, dp(16), 0);
        root.addView(content, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        content.addView(buildHeader());
        pageHost = new ScrollView(this);
        pageHost.setFillViewport(true);
        pageHost.setVerticalScrollBarEnabled(true);
        pageHost.setBackgroundColor(0xFF04070B);
        content.addView(pageHost, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        pages[0] = buildOverviewPage();
        pages[1] = buildConnectionPage();
        pages[2] = buildObdPage();
        pages[3] = buildKeepalivePage();
        pages[4] = buildSettingsPage();
        setContentView(root);
        showPage(0);
        initLoggingOnLaunch();

        if (getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("openAutoStart", true) && !BridgeService.running) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && !BridgeService.running) startBridge();
                }
            }, 450L);
        }
    }

    private LinearLayout buildSidebar() {
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(dp(10), dp(14), dp(10), dp(12));
        side.setBackground(panel(0xFF060C12, 0x661C3A4A, 0));

        TextView kicker = new TextView(this);
        kicker.setText("CAR BRIDGE");
        kicker.setTextSize(10f);
        kicker.setTextColor(0xFF3AE2FF);
        kicker.setTypeface(Typeface.MONOSPACE);
        kicker.setPadding(dp(8), 0, 0, 0);
        side.addView(kicker);

        TextView brand = new TextView(this);
        brand.setText("车机桥接");
        brand.setTextSize(21f);
        brand.setTextColor(0xFFECF6FF);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setPadding(dp(8), dp(2), 0, 0);
        side.addView(brand);

        TextView version = new TextView(this);
        version.setText("3.5.36");
        version.setTextSize(11f);
        version.setTextColor(0xFF586C80);
        version.setTypeface(Typeface.MONOSPACE);
        version.setPadding(dp(8), dp(2), 0, dp(12));
        side.addView(version);

        View line = new View(this);
        line.setBackgroundColor(0x552A5366);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lp.bottomMargin = dp(8);
        side.addView(line, lp);

        ScrollView navScroll = new ScrollView(this);
        navScroll.setVerticalScrollBarEnabled(true);
        navScroll.setScrollbarFadingEnabled(false);
        navScroll.setFillViewport(false);
        LinearLayout navList = new LinearLayout(this);
        navList.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 5; i++) {
            final int index = i;
            TextView item = new TextView(this);
            item.setText(PAGE_TITLES[i]);
            item.setTextSize(17f);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), 0, dp(8), 0);
            item.setClickable(true);
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPage(index);
                }
            });
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
            ip.bottomMargin = dp(4);
            navItems[i] = item;
            navList.addView(item, ip);
        }
        navScroll.addView(navList, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        side.addView(navScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        sidebarStatusWrap = new LinearLayout(this);
        sidebarStatusWrap.setOrientation(LinearLayout.VERTICAL);
        sidebarStatusWrap.setPadding(dp(8), dp(8), dp(8), dp(4));
        sidebarStatusText = new TextView(this);
        sidebarStatusText.setText("桥接已停止");
        sidebarStatusText.setTextSize(12f);
        sidebarStatusText.setTextColor(0xFFFFBA28);
        sidebarStatusWrap.addView(sidebarStatusText);
        sidebarStatusDetail = new TextView(this);
        sidebarStatusDetail.setText("");
        sidebarStatusDetail.setTextSize(10f);
        sidebarStatusDetail.setTextColor(0xFF586C80);
        sidebarStatusWrap.addView(sidebarStatusDetail);
        side.addView(sidebarStatusWrap);
        return side;
    }

    private LinearLayout buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(4), dp(10), dp(4), dp(8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        headerKicker = new TextView(this);
        headerKicker.setTextSize(10f);
        headerKicker.setTextColor(0xFF3AE2FF);
        headerKicker.setTypeface(Typeface.MONOSPACE);
        titles.addView(headerKicker);
        headerTitle = new TextView(this);
        headerTitle.setTextSize(27f);
        headerTitle.setTextColor(0xFFECF6FF);
        headerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(headerTitle);
        headerSub = new TextView(this);
        headerSub.setTextSize(13f);
        headerSub.setTextColor(0xFF7E94A8);
        titles.addView(headerSub);
        top.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        headerStatus = new TextView(this);
        headerStatus.setTextSize(12f);
        headerStatus.setPadding(dp(12), dp(5), dp(12), dp(5));
        headerStatus.setBackground(panel(0xFF071E1A, 0xFF00965F, 12));
        headerStatus.setTextColor(0xFF00D67A);
        top.addView(headerStatus);

        View divider = new View(this);
        divider.setBackgroundColor(0xFF1C3A4A);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        dl.topMargin = dp(6);
        header.addView(divider, dl);
        return header;
    }

    private LinearLayout newPage(LinearLayout content) {
        return content;
    }

    private LinearLayout pageContent() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(12), 0, dp(16));
        return content;
    }

    private LinearLayout buildOverviewPage() {
        LinearLayout c = pageContent();

        LinearLayout statusCard = card(c, "桥接服务");
        overviewStatus = new TextView(this);
        overviewStatus.setTextSize(26f);
        overviewStatus.setTypeface(Typeface.DEFAULT_BOLD);
        overviewStatus.setTextColor(0xFF00D67A);
        statusCard.addView(overviewStatus);
        overviewChannels = new TextView(this);
        overviewChannels.setTextSize(13f);
        overviewChannels.setTextColor(0xFFA8C0D0);
        overviewChannels.setPadding(0, dp(4), 0, dp(8));
        statusCard.addView(overviewChannels);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        overviewToggle = button("停止桥接", true);
        overviewToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (BridgeService.running) {
                    BridgeLog.log("ui", "stop bridge");
                    stopService(new Intent(MainActivity.this, BridgeService.class));
                } else {
                    BridgeLog.log("ui", "start bridge");
                    startBridge();
                }
            }
        });
        buttons.addView(overviewToggle);
        Button conn = button("连接设置", false);
        conn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { showPage(1); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(8);
        buttons.addView(conn, clp);
        statusCard.addView(buttons);

        LinearLayout channelCard = card(c, "通道状态");
        overviewPhone = infoLine(channelCard);
        overviewFrame = infoLine(channelCard);
        overviewLight = infoLine(channelCard);

        LinearLayout link = card(c, "数据链路");
        TextView linkText = new TextView(this);
        linkText.setText("高德车机版  →  CarBridge  →  PhoneHUD\n"
                + "WiFi 稳定时优先 WiFi，断开后自动切蓝牙。\n"
                + "手机开热点后由桥接自动发现手机 HUD，无需手填 IP。");
        linkText.setTextSize(13f);
        linkText.setTextColor(0xFF7E94A8);
        linkText.setLineSpacing(dp(4), 1f);
        link.addView(linkText);
        return newPage(c);
    }

    private LinearLayout buildConnectionPage() {
        LinearLayout c = pageContent();

        LinearLayout phoneCard = card(c, "手机热点");
        connPhone = new TextView(this);
        connPhone.setTextSize(22f);
        connPhone.setTypeface(Typeface.MONOSPACE);
        connPhone.setTextColor(0xFFECF6FF);
        phoneCard.addView(connPhone);
        TextView phoneHint = new TextView(this);
        phoneHint.setText("手机 HUD 监听 19800；车机连上手机热点后自动发现。");
        phoneHint.setTextSize(12f);
        phoneHint.setTextColor(0xFF6E8496);
        phoneHint.setPadding(0, dp(4), 0, dp(8));
        phoneCard.addView(phoneHint);
        Button edit = button("修改 IP / 端口", false);
        edit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { showPhoneIpDialog(); }
        });
        phoneCard.addView(edit);

        LinearLayout btCard = card(c, "蓝牙通道");
        connBt = new TextView(this);
        connBt.setTextSize(13f);
        connBt.setTextColor(0xFFB8D8E8);
        btCard.addView(connBt);

        LinearLayout wifiCard = card(c, "WiFi 通道");
        connWifi = new TextView(this);
        connWifi.setTextSize(13f);
        connWifi.setTextColor(0xFFB8D8E8);
        wifiCard.addView(connWifi);

        LinearLayout steps = card(c, "连接顺序");
        TextView st = new TextView(this);
        st.setText("1  手机开启热点\n2  车机连接该热点\n3  启动桥接\n4  自动发现手机 HUD");
        st.setTextSize(14f);
        st.setTextColor(0xFFA8C0D0);
        st.setLineSpacing(dp(5), 1f);
        steps.addView(st);
        return newPage(c);
    }

    private LinearLayout buildObdPage() {
        LinearLayout c = pageContent();

        LinearLayout conn = card(c, "OBD 连接");
        obdDeviceButton = button("选择 OBD 适配器", false);
        obdDeviceButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { pickObdDevice(); }
        });
        conn.addView(obdDeviceButton);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);
        obdConnectButton = button("连接 OBD", false);
        obdConnectButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { toggleObd(); }
        });
        row.addView(obdConnectButton);
        obdAutoConnect = new CheckBox(this);
        obdAutoConnect.setText("启动后自动连接");
        obdAutoConnect.setTextSize(12f);
        obdAutoConnect.setTextColor(0xFFECF6FF);
        obdAutoConnect.setChecked(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("obdAutoConnect", true));
        obdAutoConnect.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("obdAutoConnect", isChecked).apply();
                if (isChecked) ObdManager.startAuto(MainActivity.this);
            }
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cp.leftMargin = dp(8);
        row.addView(obdAutoConnect, cp);
        conn.addView(row);

        obdStatus = new TextView(this);
        obdStatus.setTextSize(13f);
        obdStatus.setTextColor(0xFFFFBA28);
        obdStatus.setPadding(0, dp(8), 0, dp(8));
        conn.addView(obdStatus);

        LinearLayout rpmRow = new LinearLayout(this);
        rpmRow.setOrientation(LinearLayout.HORIZONTAL);
        rpmRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView rpmLabel = new TextView(this);
        rpmLabel.setText("最大转速 ");
        rpmLabel.setTextSize(13f);
        rpmLabel.setTextColor(0xFF6E8496);
        rpmRow.addView(rpmLabel);
        obdMaxRpm = new EditText(this);
        obdMaxRpm.setText(String.valueOf(Math.round(obdRpmMax)));
        obdMaxRpm.setTextSize(14f);
        obdMaxRpm.setTextColor(0xFFECF6FF);
        obdMaxRpm.setInputType(InputType.TYPE_CLASS_NUMBER);
        obdMaxRpm.setBackground(panel(0xFF071017, 0xFF24505F, 8));
        obdMaxRpm.setPadding(dp(8), dp(6), dp(8), dp(6));
        rpmRow.addView(obdMaxRpm, new LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT));
        obdSaveMax = button("保存", false);
        obdSaveMax.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { saveObdMaxRpm(); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.leftMargin = dp(8);
        rpmRow.addView(obdSaveMax, sp);
        conn.addView(rpmRow);

        obdReset = button("平均油耗清零", false);
        obdReset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ObdManager.resetTrip();
                refreshObdUi();
            }
        });
        LinearLayout.LayoutParams rp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp2.topMargin = dp(8);
        conn.addView(obdReset, rp2);

        LinearLayout driveCard = card(c, "行驶 / 发动机");
        obdDrive = dataText(driveCard);
        LinearLayout intakeCard = card(c, "进气 / 环境");
        obdIntake = dataText(intakeCard);
        LinearLayout fuelCard = card(c, "油耗 / 燃油");
        obdFuel = dataText(fuelCard);
        LinearLayout tpmsCard = card(c, "胎压 / 胎温");
        obdTpms = dataText(tpmsCard);
        LinearLayout rawCard = card(c, "调试");
        obdRaw = dataText(rawCard);
        obdRaw.setTextSize(11f);
        return newPage(c);
    }

    private LinearLayout buildKeepalivePage() {
        LinearLayout c = pageContent();
        LinearLayout summary = card(c, "保活链路");
        TextView st = new TextView(this);
        st.setText("前台服务 · 常驻通知 · 开机自启 · 闹钟兜底 · 唤醒锁\n"
                + "如果车机系统仍然杀进程，请优先允许自启动并关闭电池优化。");
        st.setTextSize(12f);
        st.setTextColor(0xFF7E94A8);
        st.setLineSpacing(dp(4), 1f);
        summary.addView(st);

        LinearLayout boot = card(c, "开机自动启动桥接");
        autoStartCheck = new CheckBox(this);
        autoStartCheck.setText("开机后自动恢复桥接服务");
        autoStartCheck.setTextSize(14f);
        autoStartCheck.setTextColor(0xFFECF6FF);
        autoStartCheck.setChecked(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("autoStart", true));
        autoStartCheck.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("autoStart", isChecked).apply();
                if (isChecked) KeepAlive.schedule(MainActivity.this);
                else KeepAlive.cancel(MainActivity.this);
            }
        });
        boot.addView(autoStartCheck);

        PermissionRow bt = addPermissionRow(c, "蓝牙权限", "连接手机、监听蓝牙 SPP 必需",
                "去设置", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) { requestBtPermission(); }
                });
        btState = bt.state; btAction = bt.action;

        PermissionRow notif = addPermissionRow(c, "通知权限", "常驻通知 / 前台服务保活",
                "去设置", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) { requestNotificationPermission(); }
                });
        notifState = notif.state; notifAction = notif.action;

        PermissionRow battery = addPermissionRow(c, "电池优化白名单", "防止车机系统清理后台",
                "去设置", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) { requestIgnoreBattery(); }
                });
        batteryState = battery.state; batteryAction = battery.action;

        PermissionRow bg = addPermissionRow(c, "自启动 / 后台运行", "部分车机需要手动允许",
                "打开设置", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) { openAppDetails(); }
                });
        bg.state.setText("需要时在系统设置里允许");

        PermissionRow a11y = addPermissionRow(c, "无障碍保活", "让系统把桥接作为辅助功能常驻",
                "去设置", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) { openAccessibility(); }
                });
        a11yState = a11y.state; a11yAction = a11y.action;
        return newPage(c);
    }

    private LinearLayout buildSettingsPage() {
        LinearLayout c = pageContent();
        LinearLayout navCard = card(c, "导航数据源");
        navSourceGroup = new RadioGroup(this);
        navSourceGroup.setOrientation(RadioGroup.VERTICAL);
        String[] labels = {
                "自动（先试魔改 45231，再走原版广播）",
                "高德原版（标准广播）",
                "猴哥魔改版高德（TCP 45231）"
        };
        int selected = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getInt("navSource", 0);
        for (int i = 0; i < labels.length; i++) {
            final int value = i;
            RadioButton rb = new RadioButton(this);
            rb.setId(3200 + i);
            rb.setText(labels[i]);
            rb.setTextSize(14f);
            rb.setTextColor(0xFFECF6FF);
            rb.setChecked(i == selected);
            rb.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                            .putInt("navSource", value).apply();
                    BridgeLog.log("ui", "navSource=" + value);
                    Toast.makeText(MainActivity.this,
                            value == 1 ? "已切换高德原版广播" : "已切换魔改 TCP 数据源",
                            Toast.LENGTH_SHORT).show();
                }
            });
            navSourceGroup.addView(rb);
        }
        navCard.addView(navSourceGroup);

        LinearLayout startCard = card(c, "启动行为");
        openAutoStartCheck = new CheckBox(this);
        openAutoStartCheck.setText("打开 App 自动启动桥接");
        openAutoStartCheck.setTextSize(14f);
        openAutoStartCheck.setTextColor(0xFFECF6FF);
        openAutoStartCheck.setChecked(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("openAutoStart", true));
        openAutoStartCheck.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("openAutoStart", isChecked).apply();
            }
        });
        startCard.addView(openAutoStartCheck);
        TextView hint = new TextView(this);
        hint.setText("本 App 不再提供开启热点功能；热点请在车机系统中手动开启。\n"
                + "手机 IP / 端口在「连接」中设置，开机自启在「保活」中设置。");
        hint.setTextSize(12f);
        hint.setTextColor(0xFF6E8496);
        hint.setLineSpacing(dp(3), 1f);
        hint.setPadding(0, dp(8), 0, 0);
        startCard.addView(hint);

        LinearLayout logCard = card(c, "日志");
        logCheck = new CheckBox(this);
        logCheck.setText("开启运行日志");
        logCheck.setTextSize(14f);
        logCheck.setTextColor(0xFFECF6FF);
        logCheck.setChecked(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("loggingEnabled", false));
        logCheck.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                            .putBoolean("loggingEnabled", true)
                            .putBoolean("logFolderPromptPending", true)
                            .remove("logTreeUri")
                            .remove("logFolderName")
                            .apply();
                    BridgeLog.detach();
                    refreshLogUi();
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("运行日志已开启")
                            .setMessage("必须选择日志存放目录后，再退出并重新进入 CarBridge（重启桥接端）后生效。")
                            .setPositiveButton("选择目录", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    logEnablePick = true;
                                    pickLogFolder();
                                }
                            })
                            .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    logEnablePick = false;
                                    getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                                            .putBoolean("loggingEnabled", false)
                                            .putBoolean("logFolderPromptPending", false)
                                            .apply();
                                    BridgeLog.detach();
                                    logCheck.setChecked(false);
                                    refreshLogUi();
                                }
                            })
                            .setCancelable(false)
                            .show();
                } else {
                    getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                            .putBoolean("loggingEnabled", false)
                            .putBoolean("logFolderPromptPending", false)
                            .apply();
                    BridgeLog.detach();
                    refreshLogUi();
                    toast("运行日志已关闭");
                }
            }
        });
        logCard.addView(logCheck);
        TextView logHint = new TextView(this);
        logHint.setText("必须先选择日志存放目录，再退出并重新进入桥接端；否则日志不会写入。");
        logHint.setTextSize(12f);
        logHint.setTextColor(0xFF6E8496);
        logHint.setPadding(0, dp(2), 0, dp(6));
        logCard.addView(logHint);
        logFolderButton = button("选择日志文件夹", false);
        logFolderButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!getSharedPreferences("carbridge", MODE_PRIVATE)
                        .getBoolean("loggingEnabled", false)) {
                    toast("请先开启运行日志");
                    return;
                }
                logEnablePick = false;
                pickLogFolder();
            }
        });
        logCard.addView(logFolderButton);
        logStatus = new TextView(this);
        logStatus.setTextSize(12f);
        logStatus.setTextColor(0xFF7E94A8);
        logStatus.setPadding(0, dp(8), 0, 0);
        logCard.addView(logStatus);

        LinearLayout updateCard = card(c, "HUD 更新");
        TextView updateDesc = new TextView(this);
        updateDesc.setText("选择手机端 HUD 的 APK，通过 WiFi 推送到 HUD。\n"
                + "HUD 会校验 SHA-256、包名、签名和版本，校验通过后再让你选择是否更新。");
        updateDesc.setTextSize(12f);
        updateDesc.setTextColor(0xFF6E8496);
        updateDesc.setLineSpacing(dp(3), 1f);
        updateCard.addView(updateDesc);
        hudUpdateButton = button("推送 HUD 更新包", true);
        hudUpdateButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { pickHudUpdatePackage(); }
        });
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = dp(8);
        updateCard.addView(hudUpdateButton, ulp);
        hudUpdateStatus = new TextView(this);
        hudUpdateStatus.setText("尚未选择更新包");
        hudUpdateStatus.setTextSize(12f);
        hudUpdateStatus.setTextColor(0xFF7E94A8);
        hudUpdateStatus.setPadding(0, dp(8), 0, 0);
        updateCard.addView(hudUpdateStatus);

        LinearLayout about = card(c, "关于");
        TextView ver = new TextView(this);
        ver.setText("CarBridge 3.5.36  ·  PhoneHUD 3.5.36\n"
                + "OBD 采集为只读，不向 ECU 写入或复位。");
        ver.setTextSize(13f);
        ver.setTextColor(0xFFB8D8E8);
        ver.setLineSpacing(dp(4), 1f);
        about.addView(ver);
        return newPage(c);
    }

    private static class PermissionRow {
        TextView state; Button action;
        PermissionRow(TextView state, Button action) { this.state = state; this.action = action; }
    }

    private PermissionRow addPermissionRow(LinearLayout parent, String title, String desc,
                                           String buttonText, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(panel(0xFF0A121A, 0xFF1C3A4A, 12));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = dp(6);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(15f);
        name.setTextColor(0xFFECF6FF);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(name);
        TextView detail = new TextView(this);
        detail.setText(desc);
        detail.setTextSize(11f);
        detail.setTextColor(0xFF6E8496);
        texts.addView(detail);
        TextView state = new TextView(this);
        state.setTextSize(11f);
        state.setTextColor(0xFF7E94A8);
        state.setPadding(0, dp(2), 0, 0);
        texts.addView(state);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button action = button(buttonText, false);
        action.setOnClickListener(click);
        row.addView(action);
        parent.addView(row, rp);
        return new PermissionRow(state, action);
    }

    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(12));
        card.setBackground(panel(0xFF0A121A, 0xFF1C3A4A, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(17f);
        t.setTextColor(0xFFECF6FF);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 0, 0, dp(6));
        card.addView(t);
        parent.addView(card, lp);
        return card;
    }

    private TextView infoLine(LinearLayout parent) {
        TextView v = new TextView(this);
        v.setTextSize(13f);
        v.setTextColor(0xFFB8D8E8);
        v.setPadding(0, dp(3), 0, dp(3));
        parent.addView(v);
        return v;
    }

    private TextView dataText(LinearLayout parent) {
        TextView v = new TextView(this);
        v.setTextSize(14f);
        v.setTextColor(0xFFECF6FF);
        v.setTypeface(Typeface.MONOSPACE);
        v.setLineSpacing(dp(3), 1f);
        parent.addView(v);
        return v;
    }

    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(13f);
        b.setMinHeight(dp(40));
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        b.setTextColor(primary ? 0xFF031018 : 0xFF3AE2FF);
        b.setBackground(primary ? panel(0xFF3AE2FF, 0, 10) : panel(0xFF0B131B, 0x663AE2FF, 10));
        return b;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable panel(int fill, int stroke, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        if (radius > 0) d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private void showPage(int index) {
        page = Math.max(0, Math.min(4, index));
        if (pageHost != null) {
            pageHost.removeAllViews();
            if (pages[page] != null) {
                pageHost.addView(pages[page], new ScrollView.LayoutParams(
                        ScrollView.LayoutParams.MATCH_PARENT,
                        ScrollView.LayoutParams.WRAP_CONTENT));
            }
            pageHost.scrollTo(0, 0);
        }
        for (int i = 0; i < navItems.length; i++) {
            boolean active = i == page;
            navItems[i].setTextColor(active ? 0xFFECF6FF : 0xFF7E94A8);
            navItems[i].setBackground(active ? panel(0xFF0A2530, 0xFF1E4D5E, 10) : null);
        }
        headerKicker.setText(PAGE_KICKERS[page]);
        headerTitle.setText(PAGE_TITLES[page]);
        headerSub.setText(PAGE_SUBS[page]);
        updateHeaderStatus();
    }

    private void updateHeaderStatus() {
        if (headerStatus == null) return;
        String label;
        int color;
        if (page == 2) {
            label = ObdManager.isConnected() ? "OBD 已连接" : "OBD 未连接";
            color = ObdManager.isConnected() ? 0xFF00D67A : 0xFFFFBA28;
        } else {
            label = BridgeService.running ? "运行中" : "已停止";
            color = BridgeService.running ? 0xFF00D67A : 0xFFFFBA28;
        }
        headerStatus.setText(label);
        headerStatus.setTextColor(color);
        headerStatus.setBackground(panel(0xFF071E1A, color, 12));
    }

    @Override
    protected void onResume() {
        super.onResume();
        ObdManager.startAuto(this);
        handler.removeCallbacks(refresh);
        handler.post(refresh);
        if (needLogFolderPick) {
            needLogFolderPick = false;
            pickLogFolder();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
    }

    private void updateOverview() {
        if (overviewStatus == null) return;
        overviewStatus.setText(BridgeService.running ? "桥接运行中" : "桥接已停止");
        overviewStatus.setTextColor(BridgeService.running ? 0xFF00D67A : 0xFFFFBA28);
        overviewChannels.setText("蓝牙：" + BridgeService.btStatus
                + "    WiFi：" + BridgeService.wifiStatus
                + "    OBD：" + (ObdManager.isConnected() ? "已连接" : "未连接"));
        String phoneIp = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("phoneIp", "auto");
        int port = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getInt("phonePort", 19800);
        overviewPhone.setText("手机热点：" + ("auto".equalsIgnoreCase(phoneIp)
                ? "自动搜索" : phoneIp + ":" + port));
        overviewFrame.setText("最近帧：" + (BridgeService.lastFrame.isEmpty()
                ? "暂无" : BridgeService.lastFrame));
        overviewLight.setText("60073 红绿灯帧：" + BridgeService.lightFrames
                + "    最近：" + (BridgeService.lastLightFrame.isEmpty()
                ? "暂无" : BridgeService.lastLightFrame));
        overviewToggle.setText(BridgeService.running ? "停止桥接" : "启动桥接");
        if (sidebarStatusText != null) {
            sidebarStatusText.setText(BridgeService.running ? "桥接运行中" : "桥接已停止");
            sidebarStatusText.setTextColor(BridgeService.running ? 0xFF00D67A : 0xFFFFBA28);
        }
        if (sidebarStatusDetail != null) {
            sidebarStatusDetail.setText("OBD " + (ObdManager.isConnected() ? "已连接" : "未连接")
                    + " · WiFi " + (BridgeService.wifiStatus != null
                    && BridgeService.wifiStatus.contains("连接") ? "已连接" : "等待"));
        }
    }

    private void refreshConnection() {
        if (connPhone == null) return;
        String phoneIp = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("phoneIp", "auto");
        int port = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getInt("phonePort", 19800);
        connPhone.setText(("auto".equalsIgnoreCase(phoneIp)
                ? "自动搜索手机 HUD"
                : phoneIp + ":" + port)
                + "\n端口：" + port + " · 自动发现");
        String name = "?", addr = "?";
        if (adapter != null) {
            try {
                name = adapter.getName();
                addr = adapter.getAddress();
            } catch (Throwable ignored) { }
        }
        connBt.setText("车机蓝牙：" + (name == null ? "?" : name)
                + "\n地址：" + (addr == null ? "?" : addr)
                + "\n蓝牙通道：" + BridgeService.btStatus);
        connWifi.setText("WiFi 通道：" + BridgeService.wifiStatus
                + "\n本机 IP：" + wifiIps()
                + (WifiClient.lastError.isEmpty() ? "" : "\n错误：" + WifiClient.lastError));
    }

    private void refreshPermissions() {
        if (btState == null) return;
        boolean bt = hasBtPermission();
        btState.setText(bt ? "已授权" : "未授权");
        btState.setTextColor(bt ? 0xFF00D67A : 0xFFFFBA28);
        btAction.setText(bt ? "已授权" : "去授权");
        btAction.setEnabled(!bt);

        boolean notif = hasNotificationPermission();
        notifState.setText(Build.VERSION.SDK_INT >= 33
                ? (notif ? "已授权" : "未授权") : "系统版本无需授权");
        notifState.setTextColor(notif ? 0xFF00D67A : 0xFFFFBA28);
        notifAction.setText(notif ? "已授权" : "去授权");
        notifAction.setEnabled(!notif && Build.VERSION.SDK_INT >= 33);

        boolean battery = ignoringBattery();
        batteryState.setText(Build.VERSION.SDK_INT >= 23
                ? (battery ? "已加入白名单" : "未加入") : "系统版本无需设置");
        batteryState.setTextColor(battery ? 0xFF00D67A : 0xFFFFBA28);
        batteryAction.setText(battery ? "已加入" : "去设置");
        batteryAction.setEnabled(!battery && Build.VERSION.SDK_INT >= 23);

        boolean a11y = isAccessibilityEnabled();
        if (a11yState != null) {
            a11yState.setText(a11y ? "已开启" : "未开启");
            a11yState.setTextColor(a11y ? 0xFF00D67A : 0xFFFFBA28);
            a11yAction.setText(a11y ? "已开启" : "去开启");
            a11yAction.setEnabled(!a11y);
        }
    }

    private void refreshObdUi() {
        if (obdStatus == null) return;
        String st = ObdManager.status;
        if (ObdManager.isConnected() && ObdManager.fastHz > 0f) {
            st += String.format(Locale.US, " · 车速/转速 %.1fHz", ObdManager.fastHz);
        }
        obdStatus.setText(st);
        obdStatus.setTextColor(ObdManager.isConnected() ? 0xFF00D67A : 0xFFFFBA28);
        obdConnectButton.setText(ObdManager.isRunning() ? "断开 OBD" : "连接 OBD");
        if (obdDeviceButton != null) {
            if (obdDevice == null) {
                obdDeviceButton.setText("选择 OBD 适配器");
            } else {
                String n;
                try {
                    n = obdDevice.getName();
                    if (n == null || n.isEmpty()) n = obdDevice.getAddress();
                } catch (Throwable t) { n = "OBD"; }
                obdDeviceButton.setText("OBD 设备：" + n);
            }
        }
        if (obdDrive == null) return;
        String noData = "--";
        obdDrive.setText(
                "车速  " + fmt(ObdManager.values[0] != null ? String.format(Locale.US, "%.0f km/h", ObdManager.value(0)) : noData)
                + "    转速  " + fmt(ObdManager.values[1] != null ? String.format(Locale.US, "%.0f RPM", ObdManager.value(1)) : noData)
                + "\n水温  " + fmt(ObdManager.values[2] != null ? String.format(Locale.US, "%.0f°C", ObdManager.value(2)) : noData)
                + "    机油  " + fmt(ObdManager.values[3] != null ? String.format(Locale.US, "%.0f°C", ObdManager.value(3)) : noData)
                + "    电压  " + fmt(ObdManager.values[7] != null ? String.format(Locale.US, "%.2fV", ObdManager.value(7)) : noData));
        obdIntake.setText(
                "MAP  " + fmt(ObdManager.values[8] != null ? String.format(Locale.US, "%.0f kPa", ObdManager.value(8)) : noData)
                + "    IAT  " + fmt(ObdManager.values[9] != null ? String.format(Locale.US, "%.0f°C", ObdManager.value(9)) : noData)
                + "\n负荷  " + fmt(ObdManager.values[10] != null ? String.format(Locale.US, "%.1f%%", ObdManager.value(10)) : noData)
                + "    节气门  " + fmt(ObdManager.values[11] != null ? String.format(Locale.US, "%.1f%%", ObdManager.value(11)) : noData)
                + "\n车外  " + fmt((ObdManager.values[12] != null || ObdManager.values[22] != null)
                        ? String.format(Locale.US, "%.0f°C", ObdManager.values[12] != null
                        ? ObdManager.value(12) : ObdManager.value(22)) : noData)
                + "    车内  " + fmt(ObdManager.values[21] != null ? String.format(Locale.US, "%.1f°C", ObdManager.value(21)) : noData));
        String rate = ObdManager.currentFuelRate > 0f
                ? String.format(Locale.US, "%.2f L/h", ObdManager.currentFuelRate) : noData;
        String avg = ObdManager.currentFuelRate > 0f && ObdManager.value(0) > 2f
                && ObdManager.tripKm > 0.1f
                ? String.format(Locale.US, "%.1f L/100km", ObdManager.avgFuel) : noData;
        String instant = ObdManager.currentFuelRate > 0f && ObdManager.value(0) > 2f
                ? String.format(Locale.US, "%.1f L/100km", ObdManager.currentFuelRate / ObdManager.value(0) * 100f) : noData;
        obdFuel.setText(
                "燃油液位  " + fmt(ObdManager.values[4] != null ? String.format(Locale.US, "%.1f%%", ObdManager.value(4)) : noData)
                + "    燃油率  " + rate
                + "\n瞬时  " + instant + "    平均  " + avg
                + "\n累计里程  " + fmt(String.format(Locale.US, "%.1f km", ObdManager.tripKm))
                + "    最大转速  " + Math.round(ObdStore.rpmMax) + " RPM");
        String labels[] = {"左前", "右前", "左后", "右后"};
        StringBuilder tb = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (i == 2) tb.append("\n");
            float pkpa = ObdManager.value(13 + i);
            float temp = ObdManager.value(17 + i);
            tb.append(labels[i]).append("  ")
              .append(ObdManager.values[13 + i] != null ? String.format(Locale.US, "%.1f bar", pkpa / 100f) : noData)
              .append(" / ")
              .append(ObdManager.values[17 + i] != null ? String.format(Locale.US, "%.0f°C", temp) : noData)
              .append("    ");
        }
        obdTpms.setText(tb.toString());
        String fast = ObdManager.lastFastRaw; if (fast.length() > 80) fast = fast.substring(0, 80);
        String raw = ObdManager.lastRaw; if (raw.length() > 80) raw = raw.substring(0, 80);
        obdRaw.setText("FAST  " + fast + "\nRAW   " + raw);
    }

    private String fmt(String s) { return s == null ? "--" : s; }

    private void loadObdDevice() {
        String mac = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("obdMac", "");
        if (!mac.isEmpty()) {
            try {
                if (adapter != null) obdDevice = adapter.getRemoteDevice(mac);
                ObdManager.device = obdDevice;
            } catch (Throwable ignored) { }
        }
    }

    private void toggleObd() {
        if (ObdManager.isRunning()) {
            ObdManager.stop(true);
            refreshObdUi();
            return;
        }
        if (!ensureObdBtPermission()) {
            pendingObdConnect = true;
            return;
        }
        if (obdDevice == null) {
            pickObdDevice();
            return;
        }
        ObdManager.start(this, obdDevice, false);
    }

    private void pickObdDevice() {
        if (!ensureObdBtPermission()) {
            pendingObdPick = true;
            return;
        }
        if (adapter == null) { toast("车机没有蓝牙"); return; }
        Set<BluetoothDevice> bonded;
        try { bonded = adapter.getBondedDevices(); }
        catch (Throwable t) { toast("读取已配对设备失败"); return; }
        if (bonded == null || bonded.isEmpty()) {
            toast("请先在系统蓝牙里配对 OBD 适配器");
            return;
        }
        final List<BluetoothDevice> devices = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        for (BluetoothDevice d : bonded) {
            String n, a;
            try { n = d.getName(); a = d.getAddress(); }
            catch (Throwable t) { continue; }
            devices.add(d);
            labels.add((n == null || n.isEmpty() ? "未知设备" : n) + "\n" + a);
        }
        new AlertDialog.Builder(this)
                .setTitle("选择 OBD 适配器")
                .setItems(labels.toArray(new String[0]),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                obdDevice = devices.get(which);
                                ObdManager.setDevice(MainActivity.this, obdDevice);
                                refreshObdUi();
                            }
                        })
                .setNegativeButton("取消", null).show();
    }

    private boolean ensureObdBtPermission() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_OBD_BT);
            return false;
        }
        return true;
    }

    private void saveObdMaxRpm() {
        try {
            int v = Integer.parseInt(obdMaxRpm.getText().toString().trim());
            if (v < 1000 || v > 20000) { toast("最大转速需在 1000–20000 之间"); return; }
            obdRpmMax = v;
            ObdStore.rpmMax = v;
            getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                    .putFloat("obdRpmMax", v).apply();
            toast("最大转速已保存：" + v + " RPM");
        } catch (Throwable t) { toast("请输入有效数字"); }
    }

    private void initLoggingOnLaunch() {
        boolean enabled = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("loggingEnabled", false);
        if (!enabled) {
            BridgeLog.detach();
            refreshLogUi();
            return;
        }
        String raw = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("logTreeUri", "");
        Uri tree = raw == null || raw.trim().isEmpty() ? null : Uri.parse(raw);
        if (tree == null || !BridgeLog.hasWritePermission(this, tree)) {
            getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                    .remove("logTreeUri").remove("logFolderName").apply();
            if (tree == null) {
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("logFolderPromptPending", true).apply();
            }
            if (getSharedPreferences("carbridge", MODE_PRIVATE)
                    .getBoolean("logFolderPromptPending", false)) {
                needLogFolderPick = true;
            }
            refreshLogUi();
            return;
        }
        if (!BridgeLog.attach(this)) {
            getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                    .putBoolean("logFolderPromptPending", true).apply();
            needLogFolderPick = true;
            refreshLogUi();
            return;
        }
        BridgeLog.log("app", "MainActivity started, logging enabled");
        refreshLogUi();
    }

    private void pickLogFolder() {
        getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                .putBoolean("logFolderPromptPending", false).apply();
        if (Build.VERSION.SDK_INT < 21) {
            toast("日志文件夹选择需要 Android 5.0 及以上");
            return;
        }
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(pick, REQ_LOG_DIR);
        } catch (Throwable t) {
            BridgeLog.error("ui", "pick log folder failed", t);
            toast("无法打开文件夹选择器");
        }
    }

    private String logFolderName(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            Cursor cursor = getContentResolver().query(doc,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (cursor != null) {
                try {
                    if (cursor.moveToFirst()) {
                        String name = cursor.getString(0);
                        if (name != null && !name.trim().isEmpty()) return name;
                    }
                } finally {
                    cursor.close();
                }
            }
        } catch (Throwable ignored) {
        }
        return tree.getLastPathSegment() == null ? "已选文件夹" : tree.getLastPathSegment();
    }

    private void refreshLogUi() {
        if (logCheck == null || logStatus == null) return;
        boolean enabled = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("loggingEnabled", false);
        logFolderButton.setEnabled(enabled);
        if (!enabled) {
            logStatus.setText("日志已关闭");
            logStatus.setTextColor(0xFF7E94A8);
            return;
        }
        String folder = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("logFolderName", "");
        if (folder == null || folder.trim().isEmpty()) {
            logStatus.setText("等待选择日志文件夹");
            logStatus.setTextColor(0xFFFFBA28);
        } else if (!BridgeLog.isAttached()) {
            logStatus.setText("日志目录：" + folder + "（重启后生效）");
            logStatus.setTextColor(0xFFFFBA28);
        } else {
            logStatus.setText("日志目录：" + folder);
            logStatus.setTextColor(0xFF00D67A);
        }
    }

    private void pickHudUpdatePackage() {
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/vnd.android.package-archive",
                    "application/zip",
                    "application/octet-stream"
            });
            startActivityForResult(pick, REQ_PICK_UPDATE);
        } catch (Throwable t) {
            try {
                Intent get = new Intent(Intent.ACTION_GET_CONTENT);
                get.addCategory(Intent.CATEGORY_OPENABLE);
                get.setType("*/*");
                startActivityForResult(get, REQ_PICK_UPDATE);
            } catch (Throwable t2) {
                toast("无法打开文件选择器");
            }
        }
    }

    private void startHudUpdatePush(final Uri uri) {
        BridgeLog.log("ui", "HUD update push requested");
        if (hudUpdateButton != null) hudUpdateButton.setEnabled(false);
        if (hudUpdateStatus != null) {
            hudUpdateStatus.setTextColor(0xFF7E94A8);
            hudUpdateStatus.setText("正在准备推送…");
        }
        HudUpdatePusher.push(this, uri, new HudUpdatePusher.Callback() {
            @Override
            public void onProgress(final String text) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (hudUpdateStatus != null) hudUpdateStatus.setText(text);
                    }
                });
            }

            @Override
            public void onFinished(final boolean ok, final String message) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (hudUpdateButton != null) hudUpdateButton.setEnabled(true);
                        if (hudUpdateStatus != null) {
                            hudUpdateStatus.setText(message);
                            hudUpdateStatus.setTextColor(ok ? 0xFF00D67A : 0xFFFFBA28);
                        }
                        toast(message);
                    }
                });
            }
        });
    }

    private void showPhoneIpDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        box.setPadding(pad, pad, pad, pad);
        final EditText ip = new EditText(this);
        ip.setHint("手机 IP；留空或填 auto 自动搜索");
        ip.setText(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("phoneIp", "auto"));
        box.addView(ip);
        final EditText port = new EditText(this);
        port.setHint("端口，默认 19800");
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        port.setText(String.valueOf(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getInt("phonePort", 19800)));
        box.addView(port);
        new AlertDialog.Builder(this)
                .setTitle("手机热点 WiFi")
                .setMessage("手机开热点，车机连这个热点。手机 HUD 会监听 19800。")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String host = ip.getText().toString().trim();
                        if (host.isEmpty()) host = "auto";
                        int p;
                        try { p = Integer.parseInt(port.getText().toString().trim()); }
                        catch (Throwable t) { p = 19800; }
                        getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                                .putString("phoneIp", host).putInt("phonePort", p).apply();
                        BridgeLog.log("ui", "phone target=" + host + ":" + p);
                        if (BridgeService.running) {
                            stopService(new Intent(MainActivity.this, BridgeService.class));
                            startBridge();
                        }
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    private String wifiIps() {
        List<String> ips = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface n = interfaces.nextElement();
                if (!n.isUp() || n.isLoopback()) continue;
                Enumeration<InetAddress> addresses = n.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress a = addresses.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress())
                        ips.add(a.getHostAddress());
                }
            }
        } catch (Throwable ignored) { }
        if (ips.isEmpty()) return "未连接 WiFi";
        StringBuilder b = new StringBuilder();
        for (String ip : ips) {
            if (b.length() > 0) b.append(" / ");
            b.append(ip);
        }
        return b.toString();
    }

    private boolean hasBtPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private boolean ignoringBattery() {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            PowerManager p = (PowerManager) getSystemService(POWER_SERVICE);
            return p != null && p.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) { return false; }
    }

    private boolean isAccessibilityEnabled() {
        try {
            String enabled = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            String cls = KeepAliveAccessibilityService.class.getName();
            return enabled.contains(getPackageName() + "/" + cls)
                    || enabled.contains(getPackageName() + "/." + cls.substring(cls.lastIndexOf('.') + 1));
        } catch (Throwable ignored) { return false; }
    }

    private void requestBtPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            if (btRequested && !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)) {
                openAppDetails();
                return;
            }
            btRequested = true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
        } else openAppDetails();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        else openNotificationSettings();
    }

    private void requestIgnoreBattery() {
        if (Build.VERSION.SDK_INT < 23) { toast("系统版本无需设置"); return; }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (Throwable ignored) { toast("请手动在系统设置里允许后台运行"); }
        }
    }

    private void openAccessibility() {
        try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        catch (Throwable t) { openAppDetails(); }
    }

    private void openAppDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) { toast("请手动在系统设置里找到本应用"); }
    }

    private void openNotificationSettings() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                startActivity(i);
            } else openAppDetails();
        } catch (Throwable t) { openAppDetails(); }
    }

    private void startBridge() {
        if (adapter == null) { toast("本机没有蓝牙"); return; }
        if (!hasBtPermission()) {
            pendingStart = true;
            requestBtPermission();
            return;
        }
        if (!adapter.isEnabled()) {
            try { startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE); }
            catch (Throwable t) { toast("请先在系统设置里打开蓝牙"); }
            return;
        }
        Intent intent = new Intent(this, BridgeService.class);
        intent.setAction(BridgeService.ACTION_START_BT);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
            pendingStart = false;
            toast("桥接已启动");
        } catch (Throwable t) {
            BridgeLog.error("ui", "start bridge failed", t);
            toast("启动失败：" + t.getClass().getSimpleName());
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE && resultCode == RESULT_OK) startBridge();
        if (requestCode == REQ_PICK_UPDATE && resultCode == RESULT_OK && data != null
                && data.getData() != null) {
            startHudUpdatePush(data.getData());
        }
        if (requestCode == REQ_LOG_DIR) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if (flags == 0) {
                    flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                }
                try {
                    getContentResolver().takePersistableUriPermission(tree, flags);
                } catch (Throwable ignored) {
                }
                String folder = logFolderName(tree);
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putString("logTreeUri", tree.toString())
                        .putString("logFolderName", folder)
                        .putBoolean("logFolderPromptPending", false)
                        .apply();
                logEnablePick = false;
                // The chosen folder must be used by a fresh process after restart.
                BridgeLog.detach();
                refreshLogUi();
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("日志目录已选择")
                        .setMessage("目录：" + folder + "\n\n请退出并重新进入 CarBridge（重启桥接端）后开始写入日志。")
                        .setPositiveButton("退出应用", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                finishAffinity();
                            }
                        })
                        .setNegativeButton("稍后", null)
                        .show();
            } else if (logEnablePick || getSharedPreferences("carbridge", MODE_PRIVATE)
                    .getString("logTreeUri", "").isEmpty()) {
                logEnablePick = false;
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("loggingEnabled", false)
                        .putBoolean("logFolderPromptPending", false)
                        .apply();
                BridgeLog.detach();
                if (logCheck != null) logCheck.setChecked(false);
                refreshLogUi();
                toast("未选择日志目录，日志功能未开启");
            } else {
                refreshLogUi();
                toast("未选择日志目录");
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshPermissions();
        if (requestCode == REQ_BT) {
            btRequested = true;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingStart) { pendingStart = false; startBridge(); }
                else if (BridgeService.running) {
                    Intent btIntent = new Intent(this, BridgeService.class);
                    btIntent.setAction(BridgeService.ACTION_START_BT);
                    try { startService(btIntent); } catch (Throwable ignored) { }
                }
            } else {
                pendingStart = false;
                toast("没有蓝牙权限，无法启动");
            }
        } else if (requestCode == REQ_NOTIF) {
            if (grantResults.length == 0 || grantResults[0] != PackageManager.PERMISSION_GRANTED)
                toast("没有通知权限，保活通知可能不显示");
        } else if (requestCode == REQ_OBD_BT) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingObdPick) { pendingObdPick = false; pickObdDevice(); }
                else if (pendingObdConnect) { pendingObdConnect = false; toggleObd(); }
            } else {
                toast("需要蓝牙权限才能读取 OBD");
            }
        }
    }
}
