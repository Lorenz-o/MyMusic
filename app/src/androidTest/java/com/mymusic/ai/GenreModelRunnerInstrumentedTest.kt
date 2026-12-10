package com.mymusic.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GenreModelRunnerInstrumentedTest {

    @Test
    fun modelLoadsAndRunsInference() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runner = GenreModelRunner(context)

        assertTrue(
            "ExecuTorch non ha restituito 10 logits finiti con input di test",
            runner.smokeTest()
        )
    }
}
