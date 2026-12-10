//
// MIT License
//
// Copyright (c) 2016-present, Critical Blue Ltd.
//
// Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files
// (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge,
// publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so,
// subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
// MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR
// ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH
// THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

package io.approov.shapes;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.android.volley.AuthFailureError;
import com.android.volley.DefaultRetryPolicy;
import com.android.volley.NetworkError;
import com.android.volley.NetworkResponse;
import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.Response;
import com.android.volley.TimeoutError;
import com.android.volley.VolleyError;
import com.android.volley.toolbox.HttpHeaderParser;

import java.nio.charset.Charset;
import java.util.Map;

/**
 * The one request in flight. It lives outside the activity, so a dark mode switch or a rotation neither loses the
 * result nor lets a second request start. Use it on the main thread only: the app's RequestQueue also delivers its
 * results there.
 */
public final class ShapesRequest {

    /** The activity showing the requests. */
    public interface Receiver {
        void showLoading(boolean hello, String path);

        void showResult(String path, Outcome outcome);
    }

    /** The request headers. Volley asks for them on its own thread, just before it sends the request. */
    public interface Headers {
        Map<String, String> get() throws AuthFailureError;
    }

    /** Runs code on the main thread, now or after a delay. */
    interface Poster {
        void post(Runnable r);

        void postDelayed(Runnable r, long delayMillis);
    }

    /** Writes the log line. */
    interface Logger {
        void log(String line);
    }

    private static final class Loading {
        final boolean hello;
        final String path;
        Request<?> request;

        Loading(boolean hello, String path) {
            this.hello = hello;
            this.path = path;
        }
    }

    private static ShapesRequest shared;

    /** The app's only instance, created on first use. */
    public static ShapesRequest shared() {
        if (shared == null) {
            final Handler main = new Handler(Looper.getMainLooper());
            Poster poster = new Poster() {
                @Override
                public void post(Runnable r) {
                    main.post(r);
                }

                @Override
                public void postDelayed(Runnable r, long delayMillis) {
                    main.postDelayed(r, delayMillis);
                }
            };
            shared = new ShapesRequest(poster, line -> Log.i("Shapes", line), Outcome.TIMEOUT_SECONDS * 1000);
        }
        return shared;
    }

    private final Poster post;
    private final Logger log;
    private final long timeoutMillis;

    private Loading loading;
    private Receiver receiver;
    // a result that came back while no activity was attached
    private String unreadPath;
    private Outcome unread;

    ShapesRequest(Poster post, Logger log, long timeoutMillis) {
        this.post = post;
        this.log = log;
        this.timeoutMillis = timeoutMillis;
    }

    /** True while a request is in flight. */
    public boolean isBusy() {
        return loading != null;
    }

    /** Shows the request in flight, or a result that came back while the activity was being recreated. */
    public void attach(Receiver r) {
        receiver = r;
        if (loading != null) r.showLoading(loading.hello, loading.path);
        if (unread != null) {
            Outcome outcome = unread;
            unread = null;
            r.showResult(unreadPath, outcome);
        }
    }

    public void detach(Receiver r) {
        if (receiver == r) receiver = null;
    }

    /**
     * Sends a GET request through the queue, unless a request is already in flight. It never retries. The request
     * gets 15 seconds in all, the Approov token fetch included: then it is cancelled and the app shows "No response".
     */
    public void start(RequestQueue queue, String url, Headers headers, final boolean hello) {
        if (isBusy()) return;
        final Loading current = new Loading(hello, Outcome.pathOf(url));
        loading = current;
        if (receiver != null) receiver.showLoading(hello, current.path);
        current.request = new Call(url, headers, (int) timeoutMillis,
                response -> finish(current, outcomeOf(response, hello)),
                error -> finish(current, outcomeOf(error, hello)));
        queue.add(current.request);
        post.postDelayed(() -> {
            if (loading != current) return;
            current.request.cancel();
            finish(current, Outcome.timedOut());
        }, timeoutMillis);
    }

    private void finish(Loading request, Outcome outcome) {
        // the response and the timeout can both arrive: only the first counts
        if (loading != request) return;
        loading = null;
        log.log(outcome.logLine(request.path));
        if (receiver != null) {
            receiver.showResult(request.path, outcome);
        } else {
            unreadPath = request.path;
            unread = outcome;
        }
    }

    /** A response with any status, read whatever its status. */
    static Outcome outcomeOf(NetworkResponse response, boolean hello) {
        return Outcome.fromResponse(hello, response.statusCode, body(response), header(response, "X-Request-ID"));
    }

    /**
     * A Volley error. Volley puts a response with a status outside 2xx in the error, so its body is still read.
     * Volley wraps the platform's failure, such as an unknown host or a failed pinning check, in a NetworkError.
     * The Approov service layer's errors are Volley errors themselves.
     */
    static Outcome outcomeOf(VolleyError error, boolean hello) {
        if (error.networkResponse != null) return outcomeOf(error.networkResponse, hello);
        if (error instanceof TimeoutError) return Outcome.timedOut();
        if (error instanceof NetworkError && error.getCause() != null) return Outcome.fromFailure(error.getCause());
        return Outcome.fromFailure(error);
    }

    private static String body(NetworkResponse response) {
        if (response.data == null) return null;
        Charset charset;
        try {
            charset = Charset.forName(response.headers != null
                    ? HttpHeaderParser.parseCharset(response.headers, "UTF-8") : "UTF-8");
        } catch (IllegalArgumentException e) {
            charset = Charset.forName("UTF-8");
        }
        return new String(response.data, charset);
    }

    private static String header(NetworkResponse response, String name) {
        if (response.headers == null) return null;
        for (Map.Entry<String, String> header : response.headers.entrySet()) {
            if (name.equalsIgnoreCase(header.getKey())) return header.getValue();
        }
        return null;
    }

    /**
     * A GET request that hands back the raw response. It has one try with the full timeout, so Volley never
     * retries it, and it is never answered from Volley's cache.
     */
    static final class Call extends Request<NetworkResponse> {
        private final Headers headers;
        private final Response.Listener<NetworkResponse> listener;

        Call(String url, Headers headers, int timeoutMillis, Response.Listener<NetworkResponse> listener,
             Response.ErrorListener errorListener) {
            super(Method.GET, url, errorListener);
            this.headers = headers;
            this.listener = listener;
            setRetryPolicy(new DefaultRetryPolicy(timeoutMillis, 0, 1f));
            setShouldCache(false);
        }

        @Override
        public Map<String, String> getHeaders() throws AuthFailureError {
            return headers.get();
        }

        @Override
        protected Response<NetworkResponse> parseNetworkResponse(NetworkResponse response) {
            return Response.success(response, null);
        }

        @Override
        protected void deliverResponse(NetworkResponse response) {
            listener.onResponse(response);
        }
    }
}
