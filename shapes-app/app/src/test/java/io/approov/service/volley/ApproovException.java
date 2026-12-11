package io.approov.service.volley;

import com.android.volley.AuthFailureError;

/** Stand-in with the name of the service layer class, so the tests run before the service layer is added. */
public class ApproovException extends AuthFailureError {
    public ApproovException(String message) {
        super(message);
    }
}
