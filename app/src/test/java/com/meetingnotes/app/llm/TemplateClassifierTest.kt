package com.meetingnotes.app.llm

import com.meetingnotes.app.data.MinutesTemplate
import org.junit.Assert.assertEquals
import org.junit.Test

class TemplateClassifierTest {
    @Test
    fun exactLabelsMapToTemplates() {
        assertEquals(MinutesTemplate.GENERAL, TemplateClassifier.parse("General"))
        assertEquals(MinutesTemplate.STANDUP, TemplateClassifier.parse("Standup"))
        assertEquals(MinutesTemplate.ONE_ON_ONE, TemplateClassifier.parse("1:1"))
        assertEquals(MinutesTemplate.DECISION_LOG, TemplateClassifier.parse("Decision log"))
        assertEquals(MinutesTemplate.INTERVIEW, TemplateClassifier.parse("Interview"))
        assertEquals(MinutesTemplate.SALES, TemplateClassifier.parse("Sales call"))
    }

    @Test
    fun proseRepliesClassifyByKeyword() {
        assertEquals(MinutesTemplate.STANDUP, TemplateClassifier.parse("This looks like a standup meeting."))
        assertEquals(MinutesTemplate.ONE_ON_ONE, TemplateClassifier.parse("one-on-one catch-up"))
        assertEquals(MinutesTemplate.SALES, TemplateClassifier.parse("a customer call about pricing"))
    }

    @Test
    fun unknownOrAutoFallsBackToGeneral() {
        assertEquals(MinutesTemplate.GENERAL, TemplateClassifier.parse("Auto (detect)"))
        assertEquals(MinutesTemplate.GENERAL, TemplateClassifier.parse(""))
    }
}
