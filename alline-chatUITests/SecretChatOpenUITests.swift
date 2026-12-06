//
//  SecretChatOpenUITests.swift
//  alline-chatUITests
//
//  Opens a secret chat from the inbox and asserts the app is still alive
//  afterwards — the reported crash, reproduced rather than reasoned about.
//

import XCTest

final class SecretChatOpenUITests: XCTestCase {
    func testOpeningSecretChatDoesNotCrash() throws {
        let app = XCUIApplication()
        app.launch()

        let chatsTab = app.tabBars.buttons["Chats"]
        XCTAssertTrue(chatsTab.waitForExistence(timeout: 20), "app did not reach Home / Chats tab")
        chatsTab.tap()

        // Target the row by name: its "Secret chat request sent" preview can
        // sit below the fold, where it isn't hittable.
        // Filter with the search field rather than scrolling: the inbox
        // reorders constantly, and a scroll loop can sail straight past.
        let search = app.searchFields["Search chats"]
        XCTAssertTrue(search.waitForExistence(timeout: 20), "search field not found")
        search.tap()
        search.typeText("Alisa")

        let secretRow = app.staticTexts["Alisa Pashayan"]
        XCTAssertTrue(secretRow.waitForExistence(timeout: 15),
                      "no secret-chat row after filtering")
        add(screenshot("1-inbox"))
        secretRow.tap()

        // Give the chat screen — and the biometric prompt it fires — time to
        // settle, then check the app is still running rather than crashed.
        Thread.sleep(forTimeInterval: 5)
        add(screenshot("2-after-open"))

        // Tap Approve: the reported crash is on accepting, not just opening.
        let approve = app.buttons["Approve"]
        if approve.waitForExistence(timeout: 10) {
            approve.tap()
            Thread.sleep(forTimeInterval: 4)
            add(screenshot("3-after-approve"))
        } else {
            add(screenshot("3-no-approve-button"))
        }

        XCTAssertEqual(app.state, .runningForeground,
                       "app is no longer in the foreground after opening a secret chat (state: \(app.state.rawValue))")
        // A live app still shows its own chrome.
        XCTAssertTrue(app.buttons["chatHeaderProfilePill"].waitForExistence(timeout: 10)
                      || app.tabBars.buttons["Chats"].exists,
                      "neither the chat screen nor the inbox is on screen — the app likely died")
    }

    private func screenshot(_ name: String) -> XCTAttachment {
        let a = XCTAttachment(screenshot: XCUIApplication().screenshot())
        a.name = name
        a.lifetime = .keepAlways
        return a
    }
}
