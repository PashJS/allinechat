//
//  CreateChannelUITests.swift
//  alline-chatUITests
//
//  Drives the real channel-creation flow: + menu → New Channel → name →
//  Create, and asserts the sheet actually reaches its second step.
//
//  Note the server caps channels at 3 per account (MAX_CHANNELS_PER_USER).
//  Once that is hit this test legitimately fails on the cap — which the
//  sheet now surfaces verbatim instead of saying "try again", so the
//  failure message tells you which of the two it was.
//

import XCTest

final class CreateChannelUITests: XCTestCase {
    func testCreateChannelReachesInviteStep() throws {
        let app = XCUIApplication()
        app.launch()

        let chatsTab = app.tabBars.buttons["Chats"]
        XCTAssertTrue(chatsTab.waitForExistence(timeout: 20), "app did not reach Home / Chats tab")
        chatsTab.tap()

        // The "+" menu, NOT the pencil ("New chat") beside it.
        let plusMenu = app.buttons["Create group or channel"]
        XCTAssertTrue(plusMenu.waitForExistence(timeout: 15), "'+' menu button not found")
        plusMenu.tap()

        // SwiftUI renders Menu entries as menu items, which are not always
        // exposed as plain buttons.
        let newChannel = app.buttons["New Channel"].exists
            ? app.buttons["New Channel"]
            : app.menuItems["New Channel"]
        XCTAssertTrue(newChannel.waitForExistence(timeout: 10), "'New Channel' not in the + menu")
        newChannel.tap()

        let nameField = app.textFields["e.g. Alline News"]
        XCTAssertTrue(nameField.waitForExistence(timeout: 10), "channel sheet did not open")
        add(screenshot("1-channel-form"))

        nameField.tap()
        nameField.typeText("UITest Channel")

        let create = app.buttons["Create"]
        XCTAssertTrue(create.waitForExistence(timeout: 5), "Create button missing")
        create.tap()

        // Either the invite step, or the server's refusal (e.g. the cap).
        let invite = app.staticTexts["Invite link"]
        let reached = invite.waitForExistence(timeout: 20)
        add(screenshot("2-after-create"))

        if !reached {
            let err = app.staticTexts.matching(
                NSPredicate(format: "label CONTAINS[c] 'channel'")
            ).allElementsBoundByIndex.map(\.label).joined(separator: " | ")
            XCTFail("never reached the invite step. on-screen text: \(err)")
        }
    }

    private func screenshot(_ name: String) -> XCTAttachment {
        let a = XCTAttachment(screenshot: XCUIApplication().screenshot())
        a.name = name
        a.lifetime = .keepAlways
        return a
    }
}
