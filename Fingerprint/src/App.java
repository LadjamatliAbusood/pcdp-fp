import java.net.InetSocketAddress;
import java.util.concurrent.CopyOnWriteArraySet;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.json.JSONObject;

public class App extends WebSocketServer { 
    private final CopyOnWriteArraySet<WebSocket> clients = new CopyOnWriteArraySet<>();
    private final Match match;
    private final Store store;

    public App(InetSocketAddress address, Match match, Store store) { 
        super(address); 
        this.match = match;
        this.store = store;
    }

    @Override 
    public void onOpen(WebSocket conn, ClientHandshake handshake) { 
        clients.add(conn); 
    }

    @Override 
    public void onClose(WebSocket conn, int code, String reason, boolean remote) { 
        clients.remove(conn); 
    }

    @Override
    public void onMessage(WebSocket conn, String message) {
        try {
            JSONObject msg = new JSONObject(message);
            if (msg.has("action")) {
                String action = msg.getString("action");
                
                switch (action) {
                    case "reset":
                        match.resetEnrollment(this);
                        break;
                    case "start_scan":
                        if (msg.has("finger_key")) {
                            match.startNewEnrollment(msg.getString("finger_key"), this);
                        }
                        break;
                    case "batch_store":
                        System.out.println("Received batch_store command. Sending to Laravel...");
                        store.storeAllToLaravel(msg, this);
                        break;
                    case "start_match":
                        // "match_temp" triggers 3-tap match
                        match.startNewEnrollment("match_temp", this); 
                        break;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override public void onError(WebSocket conn, Exception ex) { ex.printStackTrace(); }
    @Override public void onStart() {}

    // Broadcast method
    public void broadcast(String msg) { 
        for(WebSocket ws: clients) {
            if(ws.isOpen()) ws.send(msg);
        }
    }
}
