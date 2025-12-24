import com.zkteco.biometric.FingerprintSensorEx;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.*;
import java.util.Base64;
import javax.imageio.ImageIO;
import java.awt.image.*;
import java.awt.color.ColorSpace;
import java.awt.Transparency;

public class Store {
    
    private final String LARAVEL_BASE_URL;
    private JSONArray fingerprintDatabase = new JSONArray();
    
    private byte[] lastImageBuf = null;
    private int imageWidth = 0;
    private int imageHeight = 0;

    public Store(String laravelBaseUrl) {
        this.LARAVEL_BASE_URL = laravelBaseUrl;
    }

    public JSONArray getFingerprintDatabase() { return fingerprintDatabase; }
    public int getImageWidth() { return imageWidth; }
    public int getImageHeight() { return imageHeight; }

    public void setLastImageBuf(byte[] buf) { this.lastImageBuf = buf; }
    public void setImageWidth(int width) { this.imageWidth = width; }
    public void setImageHeight(int height) { this.imageHeight = height; }

    public void fetchDatabase(App server) {
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(LARAVEL_BASE_URL + "/fingerprints"))
                    .GET()
                    .header("Content-Type", "application/json")
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                fingerprintDatabase = new JSONArray(response.body());
                System.out.println("✅ Fetched " + fingerprintDatabase.length() + " records from Laravel database.");
            } else {
                System.err.println("❌ Failed to fetch database. Status: " + response.statusCode());
                if (server != null)
                    server.broadcast("{\"action\":\"db_fetch_error\",\"log\":\"Status: " + response.statusCode() + "\"}");
            }
        } catch (Exception e) {
            System.err.println("❌ Network error fetching database: " + e.getMessage());
            if (server != null)
                server.broadcast("{\"action\":\"db_fetch_error\",\"log\":\"" + e.getMessage() + "\"}");
        }
    }

    public void storeAllToLaravel(JSONObject completePayload, App server) {
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(LARAVEL_BASE_URL + "/fingerprints"))
                    .POST(HttpRequest.BodyPublishers.ofString(completePayload.toString()))
                    .header("Content-Type","application/json")
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            System.out.println("Stored ALL fingerprints to Laravel. Status: " + response.statusCode());

            JSONObject resultMsg = new JSONObject();
            resultMsg.put("action", "store_result");
            resultMsg.put("status", response.statusCode());
            resultMsg.put("response_body", response.body());
            server.broadcast(resultMsg.toString());

        } catch(Exception e) {
            e.printStackTrace();
            JSONObject errorMsg = new JSONObject();
            errorMsg.put("action", "store_result");
            errorMsg.put("status", 500);
            errorMsg.put("response_body", "Network error: " + e.getMessage());
            server.broadcast(errorMsg.toString());
        }
    }

    public String convertToBase64Image() throws Exception {
        if (lastImageBuf == null || imageWidth <= 0 || imageHeight <= 0) return null;

        ColorModel colorModel = new ComponentColorModel(
            ColorSpace.getInstance(ColorSpace.CS_GRAY), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE
        );
        DataBuffer db = new DataBufferByte(lastImageBuf, lastImageBuf.length);
        WritableRaster raster = Raster.createInterleavedRaster(db, imageWidth, imageHeight, imageWidth, 1, new int[]{0}, null);
        BufferedImage bufferedImage = new BufferedImage(colorModel, raster, false, null);

        BufferedImage finalImage = new BufferedImage(imageWidth, imageHeight, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < imageHeight; y++) {
            for (int x = 0; x < imageWidth; x++) {
                int gray = bufferedImage.getRaster().getSample(x, y, 0);
                int rgb = (gray < 120) ? 0x000000 : 0xFFFFFF;
                finalImage.setRGB(x, y, rgb);
            }
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(finalImage, "PNG", baos); 
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    public int getParam(long deviceHandle, int code) {
        byte[] paramValue = new byte[4];
        int[] size = new int[]{4};
        FingerprintSensorEx.GetParameters(deviceHandle, code, paramValue, size);

        int value = ((paramValue[0] & 0xFF)) |
                    ((paramValue[1] & 0xFF) << 8) |
                    ((paramValue[2] & 0xFF) << 16) |
                    ((paramValue[3] & 0xFF) << 24);

        if (code == 1) this.imageWidth = value;
        if (code == 2) this.imageHeight = value;

        return value;
    }
}
    