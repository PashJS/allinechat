//
//  ProfileBackButtonUITests.swift
//  alline-chatUITests
//
//  One-off diagnostic: script the actual tap sequence the user reported as
//  broken (open a chat -> tap the header pill -> tap the profile page's back
//  button) and screenshot every step, so the failure is observed directly
//  instead of guessed at from source reading.
//

import XCTest

final class ProfileBackButtonUITests: XCTestCase {
    func testProfileBackButtonReturnsToChat() throws {
        let app = XCUIApplication()
        app.launch()

        let chatsTab = app.tabBars.buttons["Chats"]
        XCTAssertTrue(chatsTab.waitForExistence(timeout: 15), "app did not reach Home / Chats tab")
        chatsTab.tap()

        // Any row works; "alisa" is a known seeded chat.
        let row = app.staticTexts["alisa"]
        XCTAssertTrue(row.waitForExistence(timeout: 15), "chat row 'alisa' not found in inbox")
        row.tap()

        let pill = app.buttons["chatHeaderProfilePill"]
        XCTAssertTrue(pill.waitForExistence(timeout: 10), "chat header pill not found")
        add(screenshot("1-before-pill-tap"))

        pill.tap()

        let backButton = app.buttons["profileBackButton"]
        let reachedProfile = backButton.waitForExistence(timeout: 10)
        add(screenshot("2-after-pill-tap"))
        XCTAssertTrue(reachedProfile, "profile page did not open after tapping the pill")

        backButton.tap()
        // Give the zoom animation time to finish either way.
        Thread.sleep(forTimeInterval: 2)
        add(screenshot("3-after-back-tap"))

        // Real assertions, not just eyeballing the screenshot: the profile
        // page's back button should be GONE, and the chat header pill should
        // be back.
        XCTAssertFalse(backButton.exists, "back button / profile page is still on screen after tapping back")
        XCTAssertTrue(pill.waitForExistence(timeout: 5), "did not return to the chat screen after tapping back")
    }

    private func screenshot(_ name: String) -> XCTAttachment {
        let attachment = XCTAttachment(screenshot: XCUIApplication().screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        return attachment
    }
}
