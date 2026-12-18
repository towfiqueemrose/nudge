package com.example.assistantmenu

import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsActivityTest {

    @get:Rule
    val activityRule = ActivityScenarioRule(SettingsActivity::class.java)

    private val prefs = Prefs(ApplicationProvider.getApplicationContext())

    @After
    fun restorePrefs() {
        prefs.setSelected("back", true)
        prefs.enabled = true
    }

    @Test
    fun settingsControlsAreVisible() {
        onView(withId(R.id.btnAccessibility)).check(matches(isDisplayed()))
        onView(withId(R.id.seekOpacity)).perform(scrollTo()).check(matches(isDisplayed()))
        onView(withId(R.id.seekSize)).perform(scrollTo()).check(matches(isDisplayed()))
        onView(withText("Quick settings")).perform(scrollTo()).check(matches(isDisplayed()))
    }

    @Test
    fun uncheckingTileUpdatesSavedSelection() {
        prefs.setSelected("back", true)
        onView(withText("Back")).perform(click())
        assertFalse(prefs.isSelected("back"))
        assertTrue(prefs.isSelected("home"))
    }
}
