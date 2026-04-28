package com.example.water_pump;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.card.MaterialCardView;

import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends AppCompatActivity {

    private Button btnConnect;
    private ProgressBar connectProgress;
    private TextView statusText, moistureText, drynessText, logText;
    private ScrollView logScrollView;
    private MaterialCardView moistureCard;

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothSocket bluetoothSocket;
    private ConnectedThread connectedThread;
    
    // Standard Serial Port Service ID (SPP UUID) for HC-05/HC-06
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private static final int PERMISSION_REQUEST_CODE = 1;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final List<BluetoothDevice> scannedDevices = new ArrayList<>();
    private final List<String> deviceDisplayList = new ArrayList<>();

    private final BroadcastReceiver pairingReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_PAIRING_REQUEST.equals(action)) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                int type = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, BluetoothDevice.ERROR);

                if (type == BluetoothDevice.PAIRING_VARIANT_PIN) {
                    if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        device.setPin("1234".getBytes());
                    }
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        btnConnect = findViewById(R.id.btnConnect);
        connectProgress = findViewById(R.id.connectProgress);
        statusText = findViewById(R.id.statusText);
        moistureText = findViewById(R.id.moistureText);
        drynessText = findViewById(R.id.drynessText);
        logText = findViewById(R.id.logText);
        logScrollView = findViewById(R.id.logScrollView);
        moistureCard = findViewById(R.id.moistureCard);

        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        bluetoothAdapter = bluetoothManager.getAdapter();

        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pairingReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(pairingReceiver, filter);
        }

        btnConnect.setOnClickListener(v -> {
            if (bluetoothSocket != null && bluetoothSocket.isConnected()) {
                disconnect();
            } else if (checkAndRequestPermissions()) {
                showDevicePicker();
            }
        });
    }

    private void showDevicePicker() {
        if (bluetoothAdapter == null) {
            Toast.makeText(this, "Bluetooth not supported", Toast.LENGTH_SHORT).show();
            return;
        }

        if (!bluetoothAdapter.isEnabled()) {
            Toast.makeText(this, "Please enable Bluetooth", Toast.LENGTH_SHORT).show();
            return;
        }

        scannedDevices.clear();
        deviceDisplayList.clear();

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Set<BluetoothDevice> pairedDevices = bluetoothAdapter.getBondedDevices();
            if (pairedDevices != null && !pairedDevices.isEmpty()) {
                for (BluetoothDevice device : pairedDevices) {
                    scannedDevices.add(device);
                    String name = device.getName() != null ? device.getName() : "Unknown";
                    deviceDisplayList.add(name + " (Paired)\n" + device.getAddress());
                }
            }
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Select Bluetooth Module");
        if (deviceDisplayList.isEmpty()) {
            builder.setMessage("No paired devices found. Please pair your HC-05 or HC-06 in phone settings first.");
            builder.setPositiveButton("OK", null);
        } else {
            ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, deviceDisplayList);
            builder.setAdapter(adapter, (dialog, which) -> {
                connectToDevice(scannedDevices.get(which));
            });
        }
        builder.show();
    }

    private void connectToDevice(BluetoothDevice device) {
        String deviceName = "Unknown Device";
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            deviceName = device.getName() != null ? device.getName() : "Module";
        }
        
        statusText.setText("Connecting to " + deviceName + "...");
        setConnectButtonLoading(true);

        new Thread(() -> {
            boolean connected = false;
            try {
                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runOnUiThread(() -> Toast.makeText(this, "Bluetooth permission missing", Toast.LENGTH_SHORT).show());
                    return;
                }

                // Crucial: Always cancel discovery and wait a moment before connecting
                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    bluetoothAdapter.cancelDiscovery();
                    try { Thread.sleep(500); } catch (InterruptedException e) {}
                }

                // Attempt 1: Standard Secure SPP Connection
                try {
                    bluetoothSocket = device.createRfcommSocketToServiceRecord(SPP_UUID);
                    bluetoothSocket.connect();
                    connected = true;
                } catch (IOException e1) {
                    try { if (bluetoothSocket != null) bluetoothSocket.close(); } catch (Exception ignored) {}
                    
                    // Attempt 2: Insecure Connection (Common fix for HC-06)
                    try {
                        bluetoothSocket = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID);
                        bluetoothSocket.connect();
                        connected = true;
                    } catch (IOException e2) {
                        try { if (bluetoothSocket != null) bluetoothSocket.close(); } catch (Exception ignored) {}
                        
                        // Attempt 3: Fallback using reflection
                        try {
                            bluetoothSocket = (BluetoothSocket) device.getClass()
                                    .getMethod("createRfcommSocket", new Class[]{int.class})
                                    .invoke(device, 1);
                            bluetoothSocket.connect();
                            connected = true;
                        } catch (Exception e3) {
                            throw new IOException("Connection failed. Ensure module is powered, not paired to another phone, and in range.");
                        }
                    }
                }

                if (connected) {
                    runOnUiThread(() -> {
                        statusText.setText("Connected & Monitoring");
                        btnConnect.setText("Disconnect");
                        setConnectButtonLoading(false);
                    });

                    connectedThread = new ConnectedThread(bluetoothSocket);
                    connectedThread.start();
                }

            } catch (IOException e) {
                runOnUiThread(() -> {
                    statusText.setText("Connection Failed");
                    setConnectButtonLoading(false);
                    Toast.makeText(MainActivity.this, e.getMessage(), Toast.LENGTH_LONG).show();
                });
                try {
                    if (bluetoothSocket != null) bluetoothSocket.close();
                } catch (IOException e2) {}
            }
        }).start();
    }

    private class ConnectedThread extends Thread {
        private final InputStream mmInStream;

        public ConnectedThread(BluetoothSocket socket) {
            InputStream tmpIn = null;
            try {
                tmpIn = socket.getInputStream();
            } catch (IOException e) {}
            mmInStream = tmpIn;
        }

        public void run() {
            byte[] buffer = new byte[1024];
            int bytes;
            StringBuilder readMessage = new StringBuilder();

            while (true) {
                try {
                    bytes = mmInStream.read(buffer);
                    String read = new String(buffer, 0, bytes);
                    readMessage.append(read);

                    int endOfLineIndex = readMessage.indexOf("\r\n");
                    if (endOfLineIndex == -1) endOfLineIndex = readMessage.indexOf("\n");

                    if (endOfLineIndex != -1) {
                        String data = readMessage.substring(0, endOfLineIndex).trim();
                        readMessage.delete(0, endOfLineIndex + 1);
                        runOnUiThread(() -> parseAndDisplayData(data));
                    }
                } catch (IOException e) {
                    runOnUiThread(() -> disconnect());
                    break;
                }
            }
        }
    }

    private void parseAndDisplayData(String line) {
        try {
            String mPart = "";
            String dPart = "";
            String[] tokens = line.split("\\s+");
            for (String token : tokens) {
                if (token.startsWith("M:")) mPart = token.substring(2).replace("%", "").trim();
                else if (token.startsWith("D:")) dPart = token.substring(2).replace("%", "").trim();
            }

            if (!mPart.isEmpty()) {
                moistureText.setText(mPart + "%");
                addToLog("Moisture: " + mPart + "% | Dryness: " + dPart + "%");
            }

            if (!dPart.isEmpty()) {
                drynessText.setText("Dryness: " + dPart + "%");
                int drynessVal = Integer.parseInt(dPart);
                if (drynessVal > 70) {
                    moistureCard.setStrokeColor(Color.parseColor("#D32F2F"));
                    drynessText.setTextColor(Color.parseColor("#D32F2F"));
                } else if (drynessVal > 40) {
                    moistureCard.setStrokeColor(Color.parseColor("#F57C00"));
                    drynessText.setTextColor(Color.parseColor("#F57C00"));
                } else {
                    moistureCard.setStrokeColor(Color.parseColor("#2E7D32"));
                    drynessText.setTextColor(Color.parseColor("#757575"));
                }
            }
        } catch (Exception e) {}
    }

    private void addToLog(String message) {
        String timeStamp = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String logEntry = "[" + timeStamp + "] " + message + "\n";
        
        if (logText.getText().toString().equals("No data yet...")) {
            logText.setText(logEntry);
        } else {
            logText.append(logEntry);
        }
        logScrollView.post(() -> logScrollView.fullScroll(ScrollView.FOCUS_DOWN));
    }

    private void setConnectButtonLoading(boolean loading) {
        runOnUiThread(() -> {
            if (loading) {
                btnConnect.setText("");
                btnConnect.setEnabled(false);
                connectProgress.setVisibility(android.view.View.VISIBLE);
            } else {
                if (bluetoothSocket != null && bluetoothSocket.isConnected()) {
                    btnConnect.setText("Disconnect");
                    btnConnect.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#D32F2F")));
                } else {
                    btnConnect.setText("Connect Device");
                    btnConnect.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#4CAF50")));
                }
                btnConnect.setEnabled(true);
                connectProgress.setVisibility(android.view.View.GONE);
            }
        });
    }

    private void disconnect() {
        runOnUiThread(() -> {
            statusText.setText("Disconnected");
            btnConnect.setText("Connect Device");
            btnConnect.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#4CAF50")));
            moistureText.setText("--%");
            drynessText.setText("Dryness: --%");
            moistureCard.setStrokeColor(Color.parseColor("#E0E0E0"));
            drynessText.setTextColor(Color.parseColor("#757575"));
            setConnectButtonLoading(false);
        });

        if (connectedThread != null) {
            connectedThread.interrupt();
            connectedThread = null;
        }

        if (bluetoothSocket != null) {
            try {
                bluetoothSocket.close();
            } catch (IOException e) {}
            bluetoothSocket = null;
        }
    }

    private boolean checkAndRequestPermissions() {
        List<String> permissions = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN);
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }

        List<String> needed = new ArrayList<>();
        for (String p : permissions) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }

        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), PERMISSION_REQUEST_CODE);
            return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            showDevicePicker();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(pairingReceiver);
        } catch (Exception e) {}
        disconnect();
    }
}
