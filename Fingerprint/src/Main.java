import com.zkteco.biometric.FingerprintSensorEx;
import java.net.InetSocketAddress;

public class Main {

    private static volatile boolean running = true;
    private static long deviceHandle = 0;
    private static Thread captureThread;

    private static Store store;
    private static Match match;
    private static App server;

    private static final String LARAVEL_BASE_URL = "http://127.0.0.1:8000/api";
    private static final int MATCH_THRESHOLD = 50;
    private static final int DEVICE_CHECK_INTERVAL_MS = 1000;

    public static void main(String[] args) {
        store = new Store(LARAVEL_BASE_URL);
        store.fetchDatabase(null);
        match = new Match(store, MATCH_THRESHOLD);

        startServer();
        startCaptureThread();

        Runtime.getRuntime().addShutdownHook(new Thread(Main::shutdown));
    }

    private static void startServer() {
        try {
            server = new App(new InetSocketAddress(5060), match, store);
            server.start();
            System.out.println("WebSocket running at ws://localhost:5060");
        } catch (Exception e) {
            System.err.println("Failed to start WebSocket server: " + e.getMessage());
        }
    }

    private static void startCaptureThread() {
        captureThread = new Thread(() -> {
            if (!initializeSDK()) return;

            while (running) {
                waitForDevice();
                if (!running) break;
                handleFingerprintLoop();
            }
        });
        captureThread.start();
    }

    private static boolean initializeSDK() {
        while (running) {
            System.out.println("Initializing Fingerprint SDK...");
            if (FingerprintSensorEx.Init() == 0) {
                System.out.println("✅ SDK initialized successfully!");
                return true;
            }
            System.err.println("❌ SDK init failed. Retrying in 1 second...");
            sleep(DEVICE_CHECK_INTERVAL_MS);
        }
        return false;
    }

    private static void waitForDevice() {
        while (running && deviceHandle <= 0) {
            deviceHandle = FingerprintSensorEx.OpenDevice(0);
            if (deviceHandle > 0) {
                if (configureDevice()) return;
                closeDevice();
            } else {
                System.out.println("❌ Device not detected. Checking again...");
                broadcastDisconnected();
                sleep(DEVICE_CHECK_INTERVAL_MS);
            }
        }
    }

    private static boolean configureDevice() {
        try {
            match.setImageWidth(store.getParam(deviceHandle, 1));
            match.setImageHeight(store.getParam(deviceHandle, 2));

            if (match.getImageWidth() <= 0 || match.getImageHeight() <= 0) {
                System.err.println("Invalid image size. Closing device.");
                return false;
            }

            System.out.println("✅ Device connected. Image: " +
                    match.getImageWidth() + "x" + match.getImageHeight());

            store.fetchDatabase(server);
            broadcastConnected();
            return true;
        } catch (Exception e) {
            System.err.println("Device setup error: " + e.getMessage());
            return false;
        }
    }

    private static void handleFingerprintLoop() {
        byte[] imageBuf = new byte[match.getImageWidth() * match.getImageHeight()];
        byte[] template = new byte[2048];
        int[] templateLen = new int[]{2048};

        while (running && deviceHandle > 0) {
            templateLen[0] = 2048;
            int ret = FingerprintSensorEx.AcquireFingerprint(deviceHandle, imageBuf, template, templateLen);

            if (ret == 0) {
                try {
                    match.handleCapturedFingerprint(deviceHandle, imageBuf, template, templateLen[0], server);
                } catch (Exception e) {
                    System.err.println("Error in handleCapturedFingerprint: " + e.getMessage());
                }
            } else if (ret == -2005) {
                System.err.println("⚠️ Device unplugged! Restarting detection...");
                closeDevice();
                broadcastDisconnected();
                sleep(DEVICE_CHECK_INTERVAL_MS);
                return;
            } else {
                sleep(100);
            }
        }
    }

    private static void broadcastConnected() {
        server.broadcast("{\"action\":\"device_status\",\"connected\":true}");
    }

    private static void broadcastDisconnected() {
        server.broadcast("{\"action\":\"device_status\",\"connected\":false}");
    }

    private static void closeDevice() {
        if (deviceHandle > 0) {
            FingerprintSensorEx.CloseDevice(deviceHandle);
            deviceHandle = 0;
            System.out.println("USB device closed.");
        }
    }

    private static void sleep(int ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private static void shutdown() {
        running = false;
        closeDevice();
        try { if (captureThread != null) captureThread.join(); } catch (Exception ignored) {}
        FingerprintSensorEx.Terminate();
        try { if (server != null) server.stop(); } catch (Exception ignored) {}
        System.out.println("Application shut down.");
    }
}
