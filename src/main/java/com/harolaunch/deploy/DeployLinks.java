package com.harolaunch.deploy;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** One-click "import this repository" links for hosting providers. */
public final class DeployLinks {
    private DeployLinks() {}

    public static String vercel(String repositoryUrl) {
        return blank(repositoryUrl) ? null : "https://vercel.com/new/clone?repository-url=" + encode(repositoryUrl);
    }

    public static String netlify(String repositoryUrl) {
        return blank(repositoryUrl) ? null : "https://app.netlify.com/start/deploy?repository=" + encode(repositoryUrl);
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static String encode(String value) { return URLEncoder.encode(value.trim(), StandardCharsets.UTF_8); }
}
