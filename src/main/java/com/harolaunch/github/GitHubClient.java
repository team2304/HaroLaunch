package com.harolaunch.github;

import java.util.Map;

/** Minimal GitHub REST seam. Implementations throw {@link com.harolaunch.common.api.UpstreamException} on non-2xx. */
public interface GitHubClient {
    Map<String, Object> call(String method, String path, String token, Object body);
}
