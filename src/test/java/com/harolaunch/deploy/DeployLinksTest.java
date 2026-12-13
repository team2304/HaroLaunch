package com.harolaunch.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DeployLinksTest {
    @Test
    void vercelLinkEncodesRepositoryUrl() {
        assertThat(DeployLinks.vercel("https://github.com/dev/my-app"))
                .isEqualTo("https://vercel.com/new/clone?repository-url=https%3A%2F%2Fgithub.com%2Fdev%2Fmy-app");
    }

    @Test
    void netlifyLinkEncodesRepositoryUrl() {
        assertThat(DeployLinks.netlify("https://github.com/dev/my-app"))
                .isEqualTo("https://app.netlify.com/start/deploy?repository=https%3A%2F%2Fgithub.com%2Fdev%2Fmy-app");
    }

    @Test
    void missingRepositoryGivesNoLinks() {
        assertThat(DeployLinks.vercel(null)).isNull();
        assertThat(DeployLinks.netlify(" ")).isNull();
    }
}
