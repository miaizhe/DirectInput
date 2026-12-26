package com.anland.directinput;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Small bounded root shell helper (modelled on Anland's SuCommand). */
final class Su {
    static final class Result {
        final int exitCode;
        final String output;
        final boolean timedOut;
        final boolean unavailable;

        Result(int exitCode, String output, boolean timedOut, boolean unavailable) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
            this.timedOut = timedOut;
            this.unavailable = unavailable;
        }

        boolean ok() {
            return !unavailable && !timedOut && exitCode == 0;
        }
    }

    private static final int MAX_OUTPUT = 16 * 1024;

    private Su() {
    }

    static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    static Result run(String command, long timeoutMs) {
        return runWithStdin(command, null, timeoutMs);
    }

    static Result runWithStdin(String command, byte[] stdin, long timeoutMs) {
        Process process;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
        } catch (IOException e) {
            return new Result(-1, String.valueOf(e.getMessage()), false, true);
        }

        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            byte[] buffer = new byte[1024];
            try (InputStream in = process.getInputStream()) {
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    if (out.size() < MAX_OUTPUT) {
                        int keep = Math.min(n, MAX_OUTPUT - out.size());
                        out.write(buffer, 0, keep);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "direct-input-su-read");
        reader.setDaemon(true);
        reader.start();

        try {
            if (stdin != null) {
                try (OutputStream os = process.getOutputStream()) {
                    os.write(stdin);
                    os.flush();
                }
            } else {
                process.getOutputStream().close();
            }
        } catch (IOException ignored) {
            // The process may already have exited; waitFor below reports it.
        }

        boolean timedOut = false;
        try {
            if (!process.waitFor(Math.max(1, timeoutMs), TimeUnit.MILLISECONDS)) {
                timedOut = true;
                process.destroyForcibly();
                process.waitFor(1200, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
        try {
            reader.join(600);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        int code;
        try {
            code = process.exitValue();
        } catch (IllegalThreadStateException e) {
            code = -1;
        }
        return new Result(code, new String(out.toByteArray(), StandardCharsets.UTF_8),
                timedOut, false);
    }
}
