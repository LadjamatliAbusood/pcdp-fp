import com.zkteco.biometric.FingerprintSensorEx;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
public class Match {

    private byte[][] regTemplates = new byte[3][2048];
    private int[] regTemplateLen = new int[3];
    private int enrollCount = 0; // Tracks scans 1..3
    private byte[] lastCapturedTemplate = null;
    private String currentFingerKey = null; // Finger name or "match_temp"

    // --- New tracking variables ---
    private String currentFinger = null; 
    private int currentScanIndex = 0;    
    private boolean dbFetched = false;  

    private final int matchThreshold;
    private final Store store;

    public Match(Store store, int matchThreshold) {
        this.store = store;
        this.matchThreshold = matchThreshold;
    }

    // Image dimensions
    public int getImageWidth() { return store.getImageWidth(); }
    public int getImageHeight() { return store.getImageHeight(); }
    public void setImageWidth(int width) { store.setImageWidth(width); }
    public void setImageHeight(int height) { store.setImageHeight(height); }

    // --- Start a new enrollment ---
    public synchronized void startNewEnrollment(String fingerKey, App server) {
        // Ignore if same finger already scanning
        if (fingerKey.equals(currentFinger)) return;

        enrollCount = 0;
        lastCapturedTemplate = null;
        currentFingerKey = fingerKey;
        regTemplates = new byte[3][2048];
        regTemplateLen = new int[3];
        store.setLastImageBuf(null);

        // Reset tracking variables
        currentFinger = fingerKey;
        currentScanIndex = 0;
        dbFetched = false;

        server.broadcast("?? New scan started for: " + fingerKey);

        // Fetch database once per finger
        if (!dbFetched) {
            store.fetchDatabase(server);
            dbFetched = true;
        }
        System.out.println("▶️ New scan started for: " + fingerKey);
    }

    // --- Reset enrollment ---
    public synchronized void resetEnrollment(App server) {
        enrollCount = 0;
        lastCapturedTemplate = null;
        currentFingerKey = null;
        regTemplates = new byte[3][2048];
        regTemplateLen = new int[3];
        store.setLastImageBuf(null);

        currentFinger = null;
        currentScanIndex = 0;
        dbFetched = false;

        System.out.println("🔄 Enrollment reset.");
        if (server != null) server.broadcast("{\"action\":\"reset_done\"}");
    }

    // --- Handle captured fingerprint ---
    public synchronized void handleCapturedFingerprint(long deviceHandle, byte[] imageBuf, byte[] template, int len, App server) throws Exception {
        store.setLastImageBuf(Arrays.copyOf(imageBuf, imageBuf.length));
        lastCapturedTemplate = Arrays.copyOf(template, len);

        if (currentFingerKey == null) return;

        if (currentFingerKey.equals("match_temp")) {
            handleMultiScanMatch(deviceHandle, template, len, server);
        } else {
            handleEnrollmentScan(deviceHandle, template, len, server);
        }
    }

    // --- 3-tap match ---
    private void handleMultiScanMatch(long deviceHandle, byte[] template, int len, App server) throws Exception {
        String base64Image = store.convertToBase64Image();
        boolean differentFinger = false;

        if (enrollCount > 0) {
            int score = FingerprintSensorEx.DBMatch(deviceHandle, regTemplates[enrollCount - 1], template);
            if (score <= 0) differentFinger = true;
        }

        if (enrollCount >= 3) return; // Ignore extra scans

        if (!differentFinger) {
            regTemplates[enrollCount] = Arrays.copyOf(template, len);
            regTemplateLen[enrollCount] = len;
            enrollCount++;
            System.out.println("Match Scan Tap " + enrollCount + "/3 captured.");
        } else {
            System.out.println("Match Scan Tap rejected: Different finger detected.");
        }

        JSONObject progressMsg = new JSONObject();
        progressMsg.put("action", "match_scan_update");
        if (base64Image != null) progressMsg.put("current_image", base64Image);
        progressMsg.put("scan_count", enrollCount);
        if (differentFinger) progressMsg.put("log", "Please place the same finger again.");
        server.broadcast(progressMsg.toString());

        if (enrollCount == 3) {
            byte[] mergedTemplate = mergeTemplatesForMatch(deviceHandle);
            if (mergedTemplate != null) {
                System.out.println("3 Taps complete. Merging successful. Starting database match...");
                matchAgainstDatabase(deviceHandle, mergedTemplate, server);
            } else {
                System.err.println("CRITICAL: Failed to merge 3 live templates.");
                server.broadcast("{\"action\":\"match_result\",\"match_found\":false,\"log\":\"Failed to merge 3 scans.\"}");
            }
            resetEnrollment(server);
        }
    }

    private byte[] mergeTemplatesForMatch(long deviceHandle) {
        byte[] merged = new byte[2048];
        int[] mergedLen = new int[]{2048};
        try {
            int ret = FingerprintSensorEx.DBMerge(deviceHandle,
                                                 regTemplates[0], regTemplates[1], regTemplates[2],
                                                 merged, mergedLen);
            return (ret == 0) ? Arrays.copyOf(merged, mergedLen[0]) : null;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    // --- Enrollment scan ---
    private void handleEnrollmentScan(long deviceHandle, byte[] template, int len, App server) throws Exception {
        if (enrollCount >= 3) return;

        boolean differentFinger = false;
        if (enrollCount > 0) {
            int score = FingerprintSensorEx.DBMatch(deviceHandle, regTemplates[enrollCount - 1], template);
            if (score <= 0) differentFinger = true;
        }

        if (!differentFinger) {
            regTemplates[enrollCount] = Arrays.copyOf(template, len);
            regTemplateLen[enrollCount] = len;
            enrollCount++;
            currentScanIndex++;
            System.out.println("Scan " + enrollCount + "/3 enrolled for " + currentFingerKey);
        } else {
            System.out.println("Scan skipped. Place the same finger again.");
        }

        JSONObject msg = new JSONObject();
        msg.put("action", "enroll_progress");
        msg.put("scan_count", enrollCount);
        msg.put("different_finger", differentFinger);
        msg.put("finger_key", currentFingerKey);
        String base64Image = store.convertToBase64Image();
        if (base64Image != null) msg.put("current_image", base64Image);
        server.broadcast(msg.toString());

        if (enrollCount == 3) mergeTemplates(deviceHandle, server);
    }

    private void mergeTemplates(long deviceHandle, App server) throws Exception {
        byte[] merged = new byte[2048];
        int[] mergedLen = new int[]{2048};
        String fingerTag = currentFingerKey;

        int ret = FingerprintSensorEx.DBMerge(deviceHandle,
                      regTemplates[0], regTemplates[1], regTemplates[2],
                      merged, mergedLen);

        if (ret == 0) {
            String base64Template = Base64.getEncoder().encodeToString(merged);
            String base64Image = store.convertToBase64Image();
            JSONObject mergeMsg = new JSONObject();
            mergeMsg.put("action", "merge_complete");
            mergeMsg.put("merged_template", base64Template);
            mergeMsg.put("merged_image", base64Image);
            mergeMsg.put("finger_key", fingerTag);
            server.broadcast(mergeMsg.toString());
        } else {
            System.out.println("❌ Merge failed: " + ret);
            server.broadcast("{\"action\":\"merge_failure\",\"log\":\"Merge failed: " + ret + "\"}");
        }

        resetEnrollment(server);
    }

    // --- Database match ---
private void matchAgainstDatabase(long deviceHandle, byte[] template, App server) {
    JSONArray fingerprintDatabase = store.getFingerprintDatabase();
    JSONObject resultMsg = new JSONObject();
    resultMsg.put("action", "match_result");
    resultMsg.put("match_found", false);
    resultMsg.put("match_data", JSONObject.NULL);

    int bestScore = 0;
    JSONObject bestMatch = null;

    try {
        for (int i = 0; i < fingerprintDatabase.length(); i++) {
            JSONObject record = fingerprintDatabase.getJSONObject(i);

            String[] fingerKeys = { "left_thumb","left_index","left_middle","left_ring","left_pinky",
                                    "right_thumb","right_index","right_middle","right_ring","right_pinky" };

            for (String key : fingerKeys) {
                if (record.has(key) && !record.isNull(key)) {
                    byte[] dbTemplate = Base64.getDecoder().decode(record.getString(key));
                    int score = FingerprintSensorEx.DBMatch(deviceHandle, template, dbTemplate);

                    if (score > bestScore) {
                        bestScore = score;

                        // Copy all fields from record into bestMatch
                        bestMatch = new JSONObject();
                        Iterator<String> keys = record.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            bestMatch.put(k, record.get(k));
                        }

                        // Add matched finger separately
                        bestMatch.put("matched_finger", key);
                    }
                }
            }
        }

        if (bestMatch != null && bestScore >= matchThreshold) {
            resultMsg.put("match_found", true);
            resultMsg.put("match_data", bestMatch);
        }

        server.broadcast(resultMsg.toString());
    } catch (Exception e) {
        e.printStackTrace();
        resultMsg.put("log", "Match processing error: " + e.getMessage());
        server.broadcast(resultMsg.toString());
    }
}




}
