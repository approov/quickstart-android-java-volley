# Reference
This provides a reference for all of the static methods defined on `ApproovService`. These are available if you import:

```Java
import io.approov.service.volley.ApproovService;
```

Various methods may throw an `ApproovException` if there is a problem. The method `getMessage()` provides a descriptive message.

If a method throws an `ApproovNetworkException` (a subclass of `ApproovException`) then this indicates the problem was caused by a networking issue, and a user initiated retry should be allowed.

If a method throws an `ApproovRejectionException` (a subclass of `ApproovException`) the this indicates the problem was that the app failed attestation. An additional method `getARC()` provides the [Attestation Response Code](https://approov.io/docs/latest/approov-usage-documentation/#attestation-response-code), which could be provided to the user for communication with your app support to determine the reason for failure, without this being revealed to the end user. The method `getRejectionReasons()` provides the [Rejection Reasons](https://approov.io/docs/latest/approov-usage-documentation/#rejection-reasons) if the feature is enabled, providing a comma separated list of reasons why the app attestation was rejected.

## Initialize
Initializes the Approov SDK and thus enables the Approov features. The `config` will have been provided in the initial onboarding or email or can be [obtained](https://approov.io/docs/latest/approov-usage-documentation/#getting-the-initial-sdk-configuration) using the approov CLI. This will generate an error if a second attempt is made at initialization with a different `config`. Each `initialize` resets the configuration to its defaults (headers, exclusions and the service mutator), so make any other configuration calls after it.

```Java
void initialize(Context context, String config)
```

The [application context](https://developer.android.com/reference/android/content/Context#getApplicationContext()) must be provided using the `context` parameter.

It is possible to pass an empty `config` string to indicate that no underlying SDK initialization is required. Only do this if you are also using a different Approov quickstart in your app (which will use the same underlying Approov SDK) and this will have been initialized first.

## GetBaseHttpStack
Provides the Approov enabled BaseHttpStack to be used for volley. This adds Approov tokens and pinning. It is never `null`: before `initialize` it sends requests without Approov protection, and the same stack protects them once `initialize` has been called.

```Java
BaseHttpStack getBaseHttpStack()
```

## SetServiceMutator
Sets the service mutator, the object that makes the decisions of the `ApproovService` networking stack, such as whether a failed token fetch fails the request. Passing `null` puts back the default mutator, and so does each `initialize`.

```Java
void setServiceMutator(ApproovServiceMutator mutator)
```

Installation message signing is a service mutator. Install it after `initialize` as shown below:

```Java
ApproovService.setServiceMutator(
        new ApproovDefaultMessageSigning()
                .setDefaultFactory(ApproovDefaultMessageSigning.generateDefaultSignatureParametersFactory())
);
```

To make other decisions, or to combine them with message signing, implement [`ApproovServiceMutator`](https://github.com/approov/approov-service-volley/blob/main/approov-service/src/main/java/io/approov/service/volley/ApproovServiceMutator.java). See the service layer's [service mutators](https://github.com/approov/approov-service-volley/blob/main/ADVANCED.md#service-mutators) documentation.

## SetDevKey
[Sets a development key](https://approov.io/docs/latest/approov-usage-documentation/#using-a-development-key) in order to force an app to be passed. This can be used if the app has to be resigned in a test environment and would thus fail attestation otherwise.

```Java
void setDevKey(String devKey)
```

## AddSubstitutionHeader
Adds the name of a header whose value is subject to secure string substitution. If the header is present on a request sent through the Approov networking stack, its value, after any `requiredPrefix`, is used as the key of a secure string, and the secure string value is substituted. A `requiredPrefix` may be specified to deal with cases such as the use of "`Bearer `" prefixed before values in an authorization header. This applies to every request sent after the call.

```Java
void addSubstitutionHeader(String header, String requiredPrefix)
```

## AddSubstitutionQueryParam
Adds the `key` of a URL query parameter whose value is subject to secure string substitution, in the same way as `addSubstitutionHeader`.

```Java
void addSubstitutionQueryParam(String key)
```

## SubstituteHeader
Potentially substitutes a header value in the `headers` map supplied for the request to `url`. Prefer `addSubstitutionHeader`, which needs no change to your requests. This determines if the given `substitutionHeader` is present and, if so, looks at the present value and determines if it corresponds to a key of a secure string. If so then the header value is remapped to the secure string value. A `requiredPrefix` may be specified to deal with cases such as the use of "`Bearer `" prefixed before values in an authorization header. If the secure string fetch fails, the fetch status name (such as `REJECTED`) is placed instead; an `ApproovException` is thrown only if the SDK fails or the service mutator aborts the request. Note that this function should only be called by a request `getHeaders` function that provides the ephemeral header values, as the output should not be cached. Note also that this method does not exclude substitutions made in any added excluded URLs.

```Java
void substituteHeader(String url, Map<String, String> headers, String substitutionHeader, String requiredPrefix) throws ApproovException
```

## SubstituteQueryParameter
Potentially substitutes a parameter value in the `params` map supplied for the request to `url`. Prefer `addSubstitutionQueryParam`. This determines if the given substitution `queryParam` is present and, if so, looks at the present value and determines if it corresponds to a key of a secure string. If so then the parameter value is remapped to the secure string value. If the secure string fetch fails, the fetch status name (such as `REJECTED`) is placed instead; an `ApproovException` is thrown only if the SDK fails or the service mutator aborts the request. Note that this function should only be called by a request `getParams` function that provides the ephemeral params values, as the output should not be cached. Note also that this method does not exclude substitutions made in any added excluded URLs.

```Java
void substituteQueryParam(String url, Map<String, String> params, String queryParam) throws ApproovException
```

## SubstituteQueryParamInURLString
Substitutes the given `queryParameter` in the `url`. If no substitution is made then the original `url` is returned, otherwise a new one is constructed with the revised query parameter value. If there is a problem then `ApproovException` is thrown. S Note that this method does not exclude substitutions made in any added excluded URLs.

```Java
String substituteQueryParamInURLString(String url, String queryParameter) throws ApproovException
```

## AddExclusionURLRegex
Adds an exclusion URL [regular expression](https://regex101.com/) via the `urlRegex` parameter. If a URL for a request matches this regular expression then it will not be subject to any Approov protection.

```Java
void addExclusionURLRegex(String urlRegex)
```

Note that this facility must be used with *EXTREME CAUTION* due to the impact of dynamic pinning. Pinning may be applied to all domains added using Approov, and updates to the pins are received when an Approov fetch is performed. If you exclude some URLs on domains that are protected with Approov, then these will be protected with Approov pins but without a path to update the pins until a URL is used that is not excluded. Thus you are responsible for ensuring that there is always a possibility of calling a non-excluded URL, or you should make an explicit call to fetchToken if there are persistent pinning failures. Conversely, use of those option may allow a connection to be established before any dynamic pins have been received via Approov, thus potentially opening the channel to a MitM.

## RemoveExclusionURLRegex
Removes an exclusion URL regular expression (`urlRegex`) previously added using `addExclusionURLRegex`.

```Java
void removeExclusionURLRegex(String urlRegex)
```

## Precheck
Performs a precheck to determine if the app will pass attestation. This requires [secure strings](https://approov.io/docs/latest/approov-usage-documentation/#secure-strings) to be enabled for the account, although no strings need to be set up. 

```Java
void precheck() throws ApproovException
```

This throws `ApproovException` if the precheck failed. This will likely require network access so may take some time to complete, and should not be called from the UI thread.

## GetDeviceID
Gets the [device ID](https://approov.io/docs/latest/approov-usage-documentation/#extracting-the-device-id) used by Approov to identify the particular device that the SDK is running on. Note that different Approov apps on the same device will return a different ID. Moreover, the ID may be changed by an uninstall and reinstall of the app.

```Java
String getDeviceID() throws ApproovException
```

This throws `ApproovException` if there was a problem obtaining the device ID.

## SetDataHashInToken
Directly sets the [token binding](https://approov.io/docs/latest/approov-usage-documentation/#token-binding) hash to be included in subsequently fetched Approov tokens. If the hash is different from any previously set value then this will cause the next token fetch operation to fetch a new token with the correct payload data hash. The hash appears in the `pay` claim of the Approov token as a base64 encoded string of the SHA256 hash of the data. Note that the data is hashed locally and never sent to the Approov cloud service. This is an alternative to using `setBindingHeader` and you should not use both methods at the same time.

```Java
void setDataHashInToken(String data) throws ApproovException
```

This throws `ApproovException` if there was a problem changing the data hash.

## FetchToken
Performs an Approov token fetch for the given `url`. This should be used in situations where it is not possible to use the networking interception to add the token. Note that the returned token should NEVER be cached by your app, you should call this function when it is needed.

```Java
String fetchToken(String url) throws ApproovException
```

This throws `ApproovException` if there was a problem obtaining an Approov token. This may require network access so may take some time to complete, and should not be called from the UI thread.

## GetMessageSignature
Gets the [message signature](https://approov.io/docs/latest/approov-usage-documentation/#message-signing) for the given `message`. This is returned as a base64 encoded signature. This feature uses an account specific message signing key that is transmitted to the SDK after a successful fetch if the facility is enabled for the account. Note that if the attestation failed then the signing key provided is actually random so that the signature will be incorrect. An Approov token should always be included in the message being signed and sent alongside this signature to prevent replay attacks.

```Java
String getMessageSignature(String message) throws ApproovException
```

This throws `ApproovException` if there was a problem obtaining a signature.

## FetchSecureString
Fetches a [secure string](https://approov.io/docs/latest/approov-usage-documentation/#secure-strings) with the given `key` if `newDef` is `null`. Returns `null` if the `key` secure string is not defined. If `newDef` is not `null` then a secure string for the particular app instance may be defined. In this case the new value is returned as the secure string. Use of an empty string for `newDef` removes the string entry. Note that the returned string should NEVER be cached by your app, you should call this function when it is needed.

```Java
String fetchSecureString(String key, String newDef) throws ApproovException
```

This throws `ApproovException` if there was a problem obtaining the secure string. This may require network access so may take some time to complete, and should not be called from the UI thread.

## FetchCustomJWT
Fetches a [custom JWT](https://approov.io/docs/latest/approov-usage-documentation/#custom-jwts) with the given marshaled JSON `payload`.

```Java
String fetchCustomJWT(String payload) throws ApproovException
```

This throws `ApproovException` if there was a problem obtaining the custom JWT. This may require network access so may take some time to complete, and should not be called from the UI thread.
