package com.fastwifi.technician;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Small JSON client for the existing Apps Script web app. */
final class AppsScriptClient {
    private AppsScriptClient() { }

    static JSONObject post(String endpoint, JSONObject request) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setRequestMethod("POST");
            // Apps Script ContentService answers with a redirect to a one-time googleusercontent URL.
            // Do not let HttpURLConnection silently rewrite POST to GET; follow that response explicitly.
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("User-Agent", "FastWiFi-Technician-Android");
            byte[] payload = request.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload);
            }

            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                if (location == null || location.trim().isEmpty())
                    throw new Exception("Apps Script returned a redirect without a response location.");
                URL redirected = new URL(new URL(endpoint), location);
                String host = redirected.getHost().toLowerCase();
                if (!"https".equalsIgnoreCase(redirected.getProtocol()) ||
                        !(host.equals("script.googleusercontent.com") || host.endsWith(".googleusercontent.com"))) {
                    throw new Exception("Apps Script redirected to sign-in. Deploy it as a web app accessible to anyone.");
                }
                connection.disconnect();
                connection = (HttpURLConnection) redirected.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(30000);
                connection.setRequestProperty("Accept", "application/json");
                code = connection.getResponseCode();
            }

            InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (stream == null) throw new Exception("Apps Script returned HTTP " + code + " without a response body.");
            String body = readAll(stream);
            JSONObject result;
            try {
                result = new JSONObject(body);
            } catch (Exception invalidJson) {
                String preview = body.length() > 180 ? body.substring(0, 180) : body;
                throw new Exception("Apps Script did not return JSON (HTTP " + code + "). Check its deployment access and deploy the latest Code.gs. " + preview);
            }
            if (code >= 400) throw new Exception("Apps Script returned HTTP " + code + ": " + result.optString("error", body));
            if (!result.optBoolean("ok", false)) throw new Exception(result.optString("error", "Apps Script rejected the request."));
            return result;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        StringBuilder body = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) body.append(line);
        }
        return body.toString();
    }
}
