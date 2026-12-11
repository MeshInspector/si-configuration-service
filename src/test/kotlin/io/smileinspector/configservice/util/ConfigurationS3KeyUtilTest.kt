package io.smileinspector.configservice.util

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.smileinspector.configservice.model.ConfigurationScope
import java.util.UUID

class ConfigurationS3KeyUtilTest : StringSpec({
    "should include appName in user scope key" {
        val uid = UUID.fromString("00000000-0000-0000-0000-000000000001")

        buildS3Key(
            version = "1.2.3.4",
            scope = ConfigurationScope.user(uid),
            appName = "myApp",
            configName = "featureFlags.json",
        ) shouldBe "configurations/myApp/1.2.3.4/user/$uid/featureFlags.json"
    }

    "should include appName in default scope key" {
        buildS3Key(
            version = "1.2.3.4",
            scope = ConfigurationScope.Default,
            appName = "myApp",
            configName = "featureFlags.json",
        ) shouldBe "configurations/myApp/1.2.3.4/default/featureFlags.json"
    }
})
