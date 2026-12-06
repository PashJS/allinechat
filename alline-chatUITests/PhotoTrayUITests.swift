//
//  PhotoTrayUITests.swift
//  alline-chatUITests
//
//  Drives the composer's photo staging strip: pick two photos from the
//  library and confirm BOTH stage above the input bar with their own remove
//  buttons, and that removing one leaves the other.
//

import XCTest

final class PhotoTrayUITests: XCTestCase {
    func testStageTwoPhotosThenRemoveOne() throws {
        let app = XCUIApplication()
        app.launch()

        let chatsTab = app.tabBars.buttons["Chats"]
        XCTAssertTrue(chatsTab.waitForExistence(timeout: 20), "app did not reach Home / Chats tab")
        chatsTab.tap()

        let row = app.staticTexts.matching(NSPredicate(format: "label == %@", "ACT College")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 20), "chat row not found")
        row.tap()

        XCTAssertTrue(app.buttons["chatHeaderProfilePill"].waitForExistence(timeout: 25),
                      "never reached the chat screen")

        // Composer "+" → Gallery.
        let plus = app.buttons["Add attachment"]
        XCTAssertTrue(plus.waitForExistence(timeout: 10), "composer + not found")
        plus.tap()

        let gallery = app.buttons.matching(
            NSPredicate(format: "label CONTAINS[c] 'gallery' OR label CONTAINS[c] 'photo'")
        ).firstMatch
        XCTAssertTrue(gallery.waitForExistence(timeout: 10), "no gallery entry in the attach menu")
        gallery.tap()

        // System photo picker: tap the first two thumbnails, then Add.
        let images = app.scrollViews.images
        XCTAssertTrue(images.element(boundBy: 0).waitForExistence(timeout: 20),
                      "photo picker did not present")
        add(screenshot("1-picker"))
        images.element(boundBy: 0).tap()
        if images.count > 1 { images.element(boundBy: 1).tap() }

        let addButton = app.buttons["Add"]
        if addButton.waitForExistence(timeout: 5) { addButton.tap() }

        // Back in the chat: two remove buttons means two staged photos.
        let removes = app.buttons.matching(identifier: "Remove photo")
        let staged = removes.element(boundBy: 0).waitForExistence(timeout: 20)
        add(screenshot("2-staged"))
        XCTAssertTrue(staged, "no photos staged above the composer")

        let countBefore = removes.count
        XCTAssertEqual(countBefore, 2, "expected two staged photos, got \(countBefore)")

        removes.element(boundBy: 0).tap()
        Thread.sleep(forTimeInterval: 1)
        add(screenshot("3-after-remove"))
        XCTAssertEqual(removes.count, 1, "removing one photo should leave exactly one")
    }

    private func screenshot(_ name: String) -> XCTAttachment {
        let a = XCTAttachment(screenshot: XCUIApplication().screenshot())
        a.name = name
        a.lifetime = .keepAlways
        return a
    }
}
