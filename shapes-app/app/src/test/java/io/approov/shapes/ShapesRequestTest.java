package io.approov.shapes;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.android.volley.DefaultRetryPolicy;
import com.android.volley.ExecutorDelivery;
import com.android.volley.NoConnectionError;
import com.android.volley.RequestQueue;
import com.android.volley.TimeoutError;
import com.android.volley.VolleyError;
import com.android.volley.toolbox.BasicNetwork;
import com.android.volley.toolbox.HurlStack;
import com.android.volley.toolbox.NoCache;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLPeerUnverifiedException;

import io.approov.service.volley.ApproovRejectionException;

/**
 * Sends real Volley requests to a socket server on this machine. The test thread plays the main thread: Volley's
 * results and the timeout run there.
 */
public class ShapesRequestTest {
    private static final String ID = "6e91b433-a320-444d-99fb-31a61410ed39";
    private static final String CIRCLE = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n"
            + "X-Request-ID: " + ID + "\r\n\r\n{\"shape\":\"Circle\",\"status\":\"Circle (api key protected)\"}";

    private final LinkedBlockingQueue<Runnable> mainThread = new LinkedBlockingQueue<>();
    private final List<String> logs = Collections.synchronizedList(new ArrayList<>());
    private ScheduledExecutorService timers;
    private RequestQueue queue;

    private ShapesRequest requests(long timeoutMillis) {
        ShapesRequest.Poster poster = new ShapesRequest.Poster() {
            @Override
            public void post(Runnable r) {
                mainThread.add(r);
            }

            @Override
            public void postDelayed(Runnable r, long delayMillis) {
                timers.schedule(() -> mainThread.add(r), delayMillis, TimeUnit.MILLISECONDS);
            }
        };
        return new ShapesRequest(poster, logs::add, timeoutMillis);
    }

    private final ShapesRequest.Headers headers = () -> {
        Map<String, String> h = new HashMap<>();
        h.put("Api-Key", "yXClypapWNHIifHUWmBIyPFAm");
        h.put("X-Approov-Quickstart", "quickstart-android-java-volley");
        return h;
    };

    @Before
    public void setUp() {
        timers = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        queue = new RequestQueue(new NoCache(), new BasicNetwork(new HurlStack()), 1,
                new ExecutorDelivery(mainThread::add));
        queue.start();
    }

    @After
    public void tearDown() {
        queue.stop();
        timers.shutdownNow();
    }

    private static final class Screen implements ShapesRequest.Receiver {
        final List<String> shown = new ArrayList<>();

        @Override
        public void showLoading(boolean hello, String path) {
            shown.add("loading " + path);
        }

        @Override
        public void showResult(String path, Outcome outcome) {
            shown.add(outcome.pill + " " + outcome.title);
        }
    }

    // Answers every connection with the given response, or never answers when it is null. It keeps the request
    // headers it got.
    private static final class Server implements AutoCloseable {
        final ServerSocket socket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        final AtomicInteger count = new AtomicInteger();
        final List<String> headerLines = new CopyOnWriteArrayList<>();
        final List<Socket> open = new CopyOnWriteArrayList<>();

        Server(final String response) throws IOException {
            Thread thread = new Thread(() -> {
                while (true) {
                    try {
                        Socket s = socket.accept();
                        open.add(s);
                        count.incrementAndGet();
                        BufferedReader reader = new BufferedReader(
                                new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                        String line;
                        while ((line = reader.readLine()) != null && !line.isEmpty()) headerLines.add(line);
                        if (response == null) continue;
                        s.getOutputStream().write(response.getBytes(StandardCharsets.UTF_8));
                        s.close();
                    } catch (IOException e) {
                        break;
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        String url(String path) {
            return "http://127.0.0.1:" + socket.getLocalPort() + path;
        }

        @Override
        public void close() throws IOException {
            socket.close();
            for (Socket s : open) s.close();
        }
    }

    // runs what reaches the main thread until the request is done
    private void runUntilDone(ShapesRequest requests) throws InterruptedException {
        while (requests.isBusy()) {
            Runnable r = mainThread.poll(5, TimeUnit.SECONDS);
            assertNotNull("no result within 5 seconds", r);
            r.run();
        }
    }

    @Test
    public void oneTryWith15SecondsAndNoCache() {
        ShapesRequest.Call call = new ShapesRequest.Call("https://shapes.approov.io/v1/shapes/", headers, 15_000,
                response -> { }, error -> { });
        assertEquals(15_000, call.getTimeoutMs());
        assertFalse(call.shouldCache());
        try {
            call.getRetryPolicy().retry(new TimeoutError());
            fail("expected no retry");
        } catch (VolleyError expected) {
            // the policy gives up at once
        }
        assertEquals(15_000, Outcome.TIMEOUT_SECONDS * 1000);
        assertTrue(call.getRetryPolicy() instanceof DefaultRetryPolicy);
    }

    // A server that accepts the connection and never answers: the app gives up after the timeout and shows
    // "No response".
    @Test
    public void stalledServerIsNoResponse() throws Exception {
        try (Server server = new Server(null)) {
            ShapesRequest requests = requests(1_000);
            Screen screen = new Screen();
            requests.attach(screen);
            long started = System.nanoTime();
            requests.start(queue, server.url("/v1/shapes"), headers, false);
            runUntilDone(requests);
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertTrue("waited " + waited + " ms", waited >= 900 && waited <= 3_000);
            assertEquals(Arrays.asList("loading /v1/shapes", "No response Couldn't reach the server"), screen.shown);
            assertEquals(Collections.singletonList("Shapes GET /v1/shapes no-response - -"), logs);
            assertEquals(1, server.count.get());
        }
    }

    // The timeout covers the whole request. Here getHeaders stalls, as a slow Approov token fetch in the HTTP stack
    // would, so no socket timeout applies yet: the app still gives up after the timeout.
    @Test
    public void slowRequestBeforeSendingIsNoResponse() throws Exception {
        try (Server server = new Server(CIRCLE)) {
            ShapesRequest requests = requests(1_000);
            ShapesRequest.Headers slow = () -> {
                try {
                    Thread.sleep(3_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return headers.get();
            };
            long started = System.nanoTime();
            requests.start(queue, server.url("/v1/shapes"), slow, false);
            runUntilDone(requests);
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertTrue("waited " + waited + " ms", waited >= 900 && waited <= 2_000);
            assertEquals(Collections.singletonList("Shapes GET /v1/shapes no-response - -"), logs);
        }
    }

    @Test
    public void socketTimeoutIsNoResponse() {
        Outcome o = ShapesRequest.outcomeOf(new TimeoutError(), false);
        assertEquals("No response", o.pill);
        assertEquals("The request timed out after 15 seconds.", o.body);
    }

    @Test
    public void oneRequestAtATimeWithHeaders() throws Exception {
        try (Server server = new Server(CIRCLE)) {
            ShapesRequest requests = requests(15_000);
            Screen screen = new Screen();
            requests.attach(screen);
            requests.start(queue, server.url("/v1/shapes/"), headers, false);
            requests.start(queue, server.url("/v1/shapes/"), headers, false);
            requests.start(queue, server.url("/hello"), headers, true);
            assertTrue(requests.isBusy());
            runUntilDone(requests);
            assertEquals(Arrays.asList("loading /v1/shapes", "200 Circle"), screen.shown);
            assertEquals(1, server.count.get());
            assertEquals(Collections.singletonList("Shapes GET /v1/shapes 200 - " + ID), logs);
            assertTrue(server.headerLines.toString(), server.headerLines.contains("GET /v1/shapes/ HTTP/1.1"));
            assertTrue(server.headerLines.toString(), server.headerLines.contains("Api-Key: yXClypapWNHIifHUWmBIyPFAm"));
            assertTrue(server.headerLines.toString(),
                    server.headerLines.contains("X-Approov-Quickstart: quickstart-android-java-volley"));
        }
    }

    // Volley puts a 400 in an error: the body and the error object are still read.
    @Test
    public void rejectionBodyIsRead() throws Exception {
        String body = "{\"status\":\"missing approov token\",\"error\":{\"stage\":\"approov\",\"code\":\"token_missing\","
                + "\"reason\":\"the request has no Approov-Token header\",\"hint\":\"Add Approov.\",\"request_id\":\""
                + ID + "\"}}";
        try (Server server = new Server("HTTP/1.1 400 Bad Request\r\nContent-Type: application/json\r\n"
                + "Connection: close\r\n\r\n" + body)) {
            ShapesRequest requests = requests(15_000);
            Screen screen = new Screen();
            requests.attach(screen);
            requests.start(queue, server.url("/v3/shapes/"), headers, false);
            runUntilDone(requests);
            assertEquals(Arrays.asList("loading /v3/shapes", "400 The request has no Approov-Token header"),
                    screen.shown);
            assertEquals(Collections.singletonList("Shapes GET /v3/shapes 400 token_missing " + ID), logs);
        }
    }

    // A 401 reaches the app as an AuthFailureError from Volley, with the response in it, and only one request.
    @Test
    public void unauthorizedIsReadOnce() throws Exception {
        try (Server server = new Server("HTTP/1.1 401 Unauthorized\r\nContent-Type: text/plain\r\n"
                + "X-Request-ID: " + ID + "\r\nConnection: close\r\n\r\nno")) {
            ShapesRequest requests = requests(15_000);
            requests.start(queue, server.url("/v1/shapes/"), headers, false);
            runUntilDone(requests);
            assertEquals(Collections.singletonList("Shapes GET /v1/shapes 401 - " + ID), logs);
            assertEquals(1, server.count.get());
        }
    }

    @Test
    public void helloIsPlainText() throws Exception {
        try (Server server = new Server("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nConnection: close\r\n\r\n"
                + "Hello, World!")) {
            ShapesRequest requests = requests(15_000);
            Screen screen = new Screen();
            requests.attach(screen);
            requests.start(queue, server.url("/hello"), headers, true);
            runUntilDone(requests);
            assertEquals(Arrays.asList("loading /hello", "200 Connected"), screen.shown);
        }
    }

    @Test
    public void unknownHostShowsThePlatformMessage() {
        Outcome o = ShapesRequest.outcomeOf(
                new NoConnectionError(new UnknownHostException("Unable to resolve host \"shapes.approov.io\"")), false);
        assertEquals("No response", o.pill);
        assertEquals("Unable to resolve host \"shapes.approov.io\"", o.body);
    }

    @Test
    public void pinningFailureIsNotSent() {
        Outcome o = ShapesRequest.outcomeOf(new NoConnectionError(
                new SSLPeerUnverifiedException("Approov pinning: no pin matches for shapes.approov.io")), false);
        assertEquals("Not sent", o.pill);
        assertEquals("The connection failed Approov's pinning check", o.title);
        assertEquals("Approov pinning: no pin matches for shapes.approov.io", o.body);
    }

    @Test
    public void approovRejectionIsNotSent() {
        Outcome o = ShapesRequest.outcomeOf(new ApproovRejectionException("fetchToken: REJECTED", "ABCDEFGHIJ", null),
                false);
        assertEquals("Not sent", o.pill);
        assertEquals("The device failed Approov's checks", o.title);
        assertEquals("ARC: ABCDEFGHIJ. Send the ARC to Approov support to find out why.", o.hint);
    }

    // A dark mode switch while the request is in flight: the new activity shows the loading state, then the result.
    @Test
    public void resultReachesTheNewActivity() throws Exception {
        try (Server server = new Server(CIRCLE)) {
            ShapesRequest requests = requests(15_000);
            Screen old = new Screen();
            requests.attach(old);
            requests.start(queue, server.url("/v1/shapes"), headers, false);
            requests.detach(old);
            Screen recreated = new Screen();
            requests.attach(recreated);
            assertTrue(requests.isBusy());
            runUntilDone(requests);
            assertEquals(Collections.singletonList("loading /v1/shapes"), old.shown);
            assertEquals(Arrays.asList("loading /v1/shapes", "200 Circle"), recreated.shown);
        }
    }

    // The result comes back between onDestroy of the old activity and onCreate of the new one.
    @Test
    public void resultWaitsForTheNewActivity() throws Exception {
        try (Server server = new Server(CIRCLE)) {
            ShapesRequest requests = requests(15_000);
            Screen old = new Screen();
            requests.attach(old);
            requests.start(queue, server.url("/v1/shapes"), headers, false);
            requests.detach(old);
            runUntilDone(requests);
            Screen recreated = new Screen();
            requests.attach(recreated);
            assertEquals(Collections.singletonList("200 Circle"), recreated.shown);
            Screen later = new Screen();
            requests.attach(later);
            assertTrue(later.shown.isEmpty());
        }
    }
}
