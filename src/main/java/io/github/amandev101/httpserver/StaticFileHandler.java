package io.github.amandev101.httpserver;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Serves files from a root directory.
 *
 * Path-traversal defence, in layers:
 *   1. Lexical: resolve + normalize, then require the result to stay inside the root
 *      (stops "/../secret" and absolute paths like "/etc/passwd").
 *   2. Physical: toRealPath() follows symlinks, and the real location must still be inside
 *      the root (stops a symlink inside the site that points outside).
 *   3. Policy: files or folders starting with "." (.env, .git) are never served.
 * Every rejection is a plain 404, so an attacker cannot tell "forbidden" from "doesn't exist".
 * Directories serve index.html if present; there are no directory listings.
 */
public final class StaticFileHandler implements Handler {

    private final Path root;

    public StaticFileHandler(Path root) throws IOException {
        this.root = root.toRealPath();
        if (!Files.isDirectory(this.root)) {
            throw new IllegalArgumentException("Not a directory: " + root);
        }
    }

    @Override
    public HttpResponse handle(HttpRequest request) throws IOException {
        String method = request.method();
        if (!method.equals("GET") && !method.equals("HEAD")) {
            return HttpResponse.error(HttpStatus.METHOD_NOT_ALLOWED).header("Allow", "GET, HEAD");
        }

        Path file = resolveSafely(request.path());
        if (file == null) {
            return HttpResponse.error(HttpStatus.NOT_FOUND);
        }

        byte[] content = Files.readAllBytes(file);
        return new HttpResponse(HttpStatus.OK)
                .header("Content-Type", MimeTypes.forFileName(file.getFileName().toString()))
                .header("X-Content-Type-Options", "nosniff")
                .body(content);
    }

    /** @return the real, regular file to serve, or null if the request must be answered with 404 */
    private Path resolveSafely(String urlPath) throws IOException {
        try {
            Path candidate = root.resolve(urlPath.substring(1)).normalize();
            if (!candidate.startsWith(root)) {
                return null; // layer 1
            }

            Path real = candidate.toRealPath(); // throws if the file does not exist
            if (Files.isDirectory(real)) {
                real = real.resolve("index.html").toRealPath();
            }
            if (!real.startsWith(root)) {
                return null; // layer 2
            }
            if (!Files.isRegularFile(real)) {
                return null;
            }
            for (Path part : root.relativize(real)) {
                if (part.toString().startsWith(".")) {
                    return null; // layer 3
                }
            }
            return real;
        } catch (InvalidPathException | FileSystemException e) {
            return null; // bad characters, missing file, not a directory, no permission
        }
    }
}