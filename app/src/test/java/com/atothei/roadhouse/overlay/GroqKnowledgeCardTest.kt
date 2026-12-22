package com.atothei.roadhouse.overlay

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The screen-ask knowledge card (v1.0.19). Live testing on Dec 21, 2026
 * showed the assistant only describing pixels — "the screen doesn't give
 * any recommendation" — because the prompt carried zero product
 * knowledge. These tests pin the facts the card must carry and the
 * guidance that turns refusals into straight answers, so a future prompt
 * edit cannot silently drop them.
 */
class GroqKnowledgeCardTest {

    @Test
    fun systemPromptIncludesTheCard() {
        assertTrue(GroqClient.SYSTEM_PROMPT.contains(GroqClient.KNOWLEDGE_CARD))
    }

    @Test
    fun cardNamesAllThreeProductsAndTheBrand() {
        val card = GroqClient.KNOWLEDGE_CARD
        assertTrue(card.contains("AtotheI"))
        assertTrue(card.contains("RoadHouse"))
        assertTrue(card.contains("AutoHustle"))
        assertTrue(card.contains("RoadHouse Overlay"))
    }

    @Test
    fun cardCarriesThePricingAndPromoFacts() {
        val card = GroqClient.KNOWLEDGE_CARD
        assertTrue(card.contains("10 dollars a month"))
        assertTrue(card.contains("30 dollars a month"))
        assertTrue(card.contains("PLUS1FREE"))
        assertTrue(card.contains("January 31, 2027"))
    }

    @Test
    fun cardCarriesTheSignatureFeatures() {
        val card = GroqClient.KNOWLEDGE_CARD
        assertTrue(card.contains("Schedule C Tax Engine"))
        assertTrue(card.contains("AI Mechanic"))
        assertTrue(card.contains("OBD-II"))
        assertTrue(card.contains("PDF shop tickets"))
        assertTrue(card.contains("mechanic and tow directory"))
        assertTrue(card.contains("never auto-accepts or declines"))
    }

    @Test
    fun cardTellsTheModelToRecommendInsteadOfRefusing() {
        val card = GroqClient.KNOWLEDGE_CARD
        assertTrue(card.contains("whether you recommend them"))
        assertTrue(card.contains("Do not say the screen gives no recommendation"))
    }

    @Test
    fun cardForbidsInventingTheDriversNumbers() {
        val card = GroqClient.KNOWLEDGE_CARD
        assertTrue(card.contains("never invent figures"))
        assertTrue(card.contains("only what is on the screen"))
    }

    @Test
    fun cardStaysTightEnoughForEveryRequest() {
        // It rides in the system prompt on every ask(); keep it lean.
        assertTrue(GroqClient.KNOWLEDGE_CARD.split(Regex("\\s+")).size <= 350)
    }
}
