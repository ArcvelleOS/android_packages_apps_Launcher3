package com.android.launcher3.smartspace;

import static com.android.launcher3.util.Executors.MAIN_EXECUTOR;
import static com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import com.android.launcher3.R;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

final class SmartspaceBluetoothController {
    private static final String TAG = "SmartspaceBluetooth";
    private static final String ACTION_BATTERY_LEVEL_CHANGED =
            "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED";
    private static final int METADATA_MAIN_ICON = 5;
    private static final int METADATA_UNTETHERED_LEFT_BATTERY = 10;
    private static final int METADATA_UNTETHERED_RIGHT_BATTERY = 11;
    private static final int METADATA_UNTETHERED_CASE_BATTERY = 12;
    private static final int METADATA_UNTETHERED_LEFT_CHARGING = 13;
    private static final int METADATA_UNTETHERED_RIGHT_CHARGING = 14;
    private static final int METADATA_UNTETHERED_CASE_CHARGING = 15;
    private static final int METADATA_MAIN_BATTERY = 18;
    private static final int METADATA_MAIN_CHARGING = 19;
    private static final long[] IMAGE_RETRY_DELAYS = {1000, 3000, 10000};

    private static final Method sIsConnectedMethod = resolveMethod(BluetoothDevice.class, "isConnected");
    private static final Method sGetBatteryLevelMethod = resolveMethod(BluetoothDevice.class, "getBatteryLevel");
    private static final Method sGetMetadataMethod = resolveMethod(BluetoothDevice.class, "getMetadata", int.class);

    private final Context mContext;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final BluetoothAdapter mAdapter;
    private final Consumer<List<SmartspaceCard>> mListener;
    private final Map<BluetoothDevice, DeviceState> mDevices = new LinkedHashMap<>();
    private boolean mActive;

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refresh();
        }
    };

    SmartspaceBluetoothController(Context context, Consumer<List<SmartspaceCard>> listener) {
        mContext = context;
        mListener = listener;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        mAdapter = manager == null ? null : manager.getAdapter();
    }

    private static Method resolveMethod(Class<?> cls, String name, Class<?>... params) {
        try {
            Method m = cls.getMethod(name, params);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    void start() {
        if (mActive || mAdapter == null || mContext.checkSelfPermission(
                Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return;
        mActive = true;
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ALIAS_CHANGED);
        filter.addAction(ACTION_BATTERY_LEVEL_CHANGED);
        mContext.registerReceiver(mReceiver, filter, Context.RECEIVER_EXPORTED);
        refresh();
    }

    void stop() {
        if (!mActive) return;
        mActive = false;
        mContext.unregisterReceiver(mReceiver);
        for (DeviceState state : mDevices.values()) {
            state.imageGeneration++;
            if (state.imageRetry != null) mHandler.removeCallbacks(state.imageRetry);
        }
        mDevices.clear();
    }

    private static boolean isDeviceConnected(BluetoothDevice device) {
        if (sIsConnectedMethod == null) return false;
        try {
            Object result = sIsConnectedMethod.invoke(device);
            return Boolean.TRUE.equals(result);
        } catch (Exception e) {
            return false;
        }
    }

    private static int getBatteryLevelCompat(BluetoothDevice device) {
        if (sGetBatteryLevelMethod == null) return -1;
        try {
            Object result = sGetBatteryLevelMethod.invoke(device);
            return result instanceof Integer ? (Integer) result : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private void refresh() {
        if (!mActive) return;
        Set<BluetoothDevice> connected = new HashSet<>();
        try {
            if (mAdapter.isEnabled()) {
                for (BluetoothDevice device : mAdapter.getBondedDevices()) {
                    if (isDeviceConnected(device)) connected.add(device);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot query connected Bluetooth devices", e);
        }
        for (BluetoothDevice device : new ArrayList<>(mDevices.keySet())) {
            if (!connected.contains(device)) {
                DeviceState removed = mDevices.remove(device);
                if (removed != null) {
                    removed.imageGeneration++;
                    if (removed.imageRetry != null) mHandler.removeCallbacks(removed.imageRetry);
                }
            }
        }
        List<BluetoothDevice> ordered = new ArrayList<>(connected);
        ordered.sort(Comparator.comparing(BluetoothDevice::getAddress));
        for (BluetoothDevice device : ordered) {
            DeviceState state = mDevices.get(device);
            if (state == null) {
                state = new DeviceState(device);
                mDevices.put(device, state);
            }
            loadImage(state, false);
        }
        publish();
    }

    private void publish() {
        if (!mActive) return;
        List<SmartspaceCard> cards = new ArrayList<>();
        for (DeviceState state : mDevices.values()) {
            BluetoothDevice device = state.device;
            try {
                String name = device.getAlias();
                if (TextUtils.isEmpty(name)) {
                    name = mContext.getString(R.string.smartspace_bluetooth_device);
                }
                List<String> batteries = new ArrayList<>();
                addBattery(batteries, device, METADATA_UNTETHERED_LEFT_BATTERY,
                        METADATA_UNTETHERED_LEFT_CHARGING,
                        R.string.smartspace_bluetooth_left_battery);
                addBattery(batteries, device, METADATA_UNTETHERED_RIGHT_BATTERY,
                        METADATA_UNTETHERED_RIGHT_CHARGING,
                        R.string.smartspace_bluetooth_right_battery);
                addBattery(batteries, device, METADATA_UNTETHERED_CASE_BATTERY,
                        METADATA_UNTETHERED_CASE_CHARGING,
                        R.string.smartspace_bluetooth_case_battery);
                if (batteries.isEmpty()) {
                    int level = batteryMetadata(device, METADATA_MAIN_BATTERY);
                    if (level < 0) level = getBatteryLevelCompat(device);
                    if (level >= 0 && level <= 100) {
                        batteries.add(batteryText(level, R.string.smartspace_bluetooth_battery,
                                metadata(device, METADATA_MAIN_CHARGING)));
                    }
                }
                cards.add(new SmartspaceCard("bluetooth_" + device.getAddress(),
                        SmartspaceEvent.BLUETOOTH, name,
                        mContext.getString(R.string.smartspace_bluetooth_connected),
                        TextUtils.join(" · ", batteries), state.image,
                        SmartspaceCard.action(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS), null),
                        0));
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot read Bluetooth device", e);
            }
        }
        mListener.accept(cards);
    }

    private void addBattery(List<String> items, BluetoothDevice device, int batteryKey,
            int chargingKey, int label) {
        int level = batteryMetadata(device, batteryKey);
        if (level >= 0) items.add(batteryText(level, label, metadata(device, chargingKey)));
    }

    private String batteryText(int level, int label, String charging) {
        String text = mContext.getString(label, level);
        return Boolean.parseBoolean(charging)
                ? mContext.getString(R.string.smartspace_bluetooth_charging, text) : text;
    }

    private static int batteryMetadata(BluetoothDevice device, int key) {
        return parseBattery(metadata(device, key));
    }

    private static int parseBattery(String value) {
        if (value == null) return -1;
        try {
            int level = Integer.parseInt(value);
            return level >= 0 && level <= 100 ? level : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String metadata(BluetoothDevice device, int key) {
        if (sGetMetadataMethod == null) return null;
        try {
            byte[] value = (byte[]) sGetMetadataMethod.invoke(device, key);
            return value == null ? null : new String(value, StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return null;
        }
    }

    private void loadImage(DeviceState state, boolean force) {
        String value = metadata(state.device, METADATA_MAIN_ICON);
        Uri uri = TextUtils.isEmpty(value) ? null : Uri.parse(value);
        if (uri != null && !"content".equals(uri.getScheme())
                && !"android.resource".equals(uri.getScheme())) uri = null;
        boolean sameUri = Objects.equals(uri, state.imageUri);
        if (!force && sameUri && (state.imageLoading || state.image != null)) return;
        if (state.imageRetry != null) {
            mHandler.removeCallbacks(state.imageRetry);
            state.imageRetry = null;
        }
        if (!sameUri || force) state.imageAttempts = 0;
        if (!sameUri) state.image = null;
        state.imageUri = uri;
        int generation = ++state.imageGeneration;
        state.imageLoading = uri != null;
        if (uri == null) {
            state.image = null;
            return;
        }
        state.imageAttempts++;
        final Uri imageUri = uri;
        UI_HELPER_EXECUTOR.execute(() -> {
            Icon image = null;
            try {
                image = decodeImage(imageUri);
            } catch (Exception e) {
                Log.w(TAG, "Cannot load Bluetooth device artwork", e);
            }
            final Icon result = image;
            MAIN_EXECUTOR.execute(() -> {
                if (!mActive || mDevices.get(state.device) != state
                        || state.imageGeneration != generation) return;
                state.imageLoading = false;
                if (result != null) state.image = result;
                if (result == null && state.imageAttempts <= IMAGE_RETRY_DELAYS.length) {
                    state.imageRetry = () -> {
                        state.imageRetry = null;
                        if (mActive && mDevices.get(state.device) == state) loadImage(state, false);
                    };
                    mHandler.postDelayed(state.imageRetry,
                            IMAGE_RETRY_DELAYS[state.imageAttempts - 1]);
                }
                publish();
            });
        });
    }

    private Icon decodeImage(Uri uri) throws java.io.IOException {
        if ("content".equals(uri.getScheme())) {
            try {
                mContext.getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) { }
        }
        Bitmap bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(
                mContext.getContentResolver(), uri), (decoder, info, source) -> {
                    int largest = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                    if (largest > 256) {
                        float scale = 256f / largest;
                        decoder.setTargetSize(Math.max(1,
                                Math.round(info.getSize().getWidth() * scale)), Math.max(1,
                                Math.round(info.getSize().getHeight() * scale)));
                    }
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
        return Icon.createWithBitmap(bitmap);
    }

    private static final class DeviceState {
        final BluetoothDevice device;
        Uri imageUri;
        Icon image;
        int imageGeneration;
        boolean imageLoading;
        int imageAttempts;
        Runnable imageRetry;

        DeviceState(BluetoothDevice device) {
            this.device = device;
        }
    }
}
