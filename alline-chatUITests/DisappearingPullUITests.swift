//
//  DisappearingPullUITests.swift
//  alline-chatUITests
//
//  Diagnostic for the pull-past-the-bottom disappearing-messages affordance,
//  which has now failed five times on reasoning alone. This performs the
//  actual gesture and asserts on what is really on screen, so the behaviour
//  is OBSERVED rather than argued about.
//

import XCTest

final class DisappearingPullUITests: XCTestCase {

    /// Drag upward from low on the thread to high — i.e. reach past the end —
    /// holding at the top so the ring has time to charge.
    func testPullPastBottomRevealsDisappearingAffordance() throws {
        let app = XCUIApplication()
        app.launch()

        let chatsTab = app.tabBars.buttons["Chats"]
        XCTAssertTrue(chatsTab.waitForExistence(timeout: 20), "app did not reach Home / Chats tab")
        chatsTab.tap()

        // A group: always an open thread with a real composer. A 1:1 stuck in
        // "Message request sent" has a banner there instead, and the drag
        // below would start on that banner rather than on the messages.
        let row = app.staticTexts.matching(NSPredicate(format: "label == %@", "ACT College")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 20), "chat row not found in inbox")
        row.tap()

        let pill = app.buttons["chatHeaderProfilePill"]
        XCTAssertTrue(pill.waitForExistence(timeout: 25), "never reached the chat screen")
        // Let the thread settle at the bottom before touching it.
        Thread.sleep(forTimeInterval: 2)
        add(screenshot("0-chat-open"))

        // The outcome is asserted on, not the transient overlay: a screenshot
        // can only be taken once the synthetic finger has already lifted, by
        // which point the affordance has sprung away. Committing the pull
        // posts a system notice into the thread, and only a fully-charged
        // ring can commit — so a new notice is proof the whole chain ran.
        let noticesBefore = app.staticTexts.matching(
            NSPredicate(format: "label CONTAINS[c] 'disappearing messages'")
        ).count

        // Drag from just above the composer up toward the header, and HOLD —
        // press(forDuration:thenDragTo:withVelocity:) keeps the finger down at
        // the destination, which is what the one-second ring charge needs.
        // Both ends must sit INSIDE the message list. Starting lower puts the
        // finger on the composer / request banner, which is a safe-area inset
        // rather than scrollable content, so nothing moves at all.
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.18))

        start.press(
            forDuration: 0.05,
            thenDragTo: end,
            withVelocity: .slow,
            thenHoldForDuration: 1.6
        )
        add(screenshot("1-during-pull-hold"))

        // Give the commit's round trip time to land its notice.
        Thread.sleep(forTimeInterval: 3)
        add(screenshot("2-after-release"))

        let noticesAfter = app.staticTexts.matching(
            NSPredicate(format: "label CONTAINS[c] 'disappearing messages'")
        ).count

        XCTAssertGreaterThan(
            noticesAfter, noticesBefore,
            "pulling past the end and holding did not toggle the disappearing timer "
            + "(notices before: \(noticesBefore), after: \(noticesAfter))"
        )
    }

    private func screenshot(_ name: String) -> XCTAttachment {
        let attachment = XCTAttachment(screenshot: XCUIApplication().screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        return attachment
    }
}
