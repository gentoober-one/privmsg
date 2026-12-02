import Foundation
import XCTest
@testable import PrivmsgCore

final class ProtocolValidatorTests: XCTestCase {
    private let conversation = String(repeating: "a", count: 64)
    private let identifier = String(repeating: "b", count: 64)
    private let sender = String(repeating: "A", count: 40)
    private let recipient = String(repeating: "B", count: 40)
    private let now: Int64 = 1_800_000_000
    private var onion: String { String(repeating: "a", count: 55) + "d.onion" }

    private func json(_ object: [String: Any]) throws -> Data {
        try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys])
    }

    private func invite() -> [String: Any] {
        ["v": 1, "conversation": conversation, "onion": onion,
         "fingerprint": sender, "token": identifier, "expires": now + 86_400]
    }

    private func message() -> [String: Any] {
        ["v": 1, "conversation": conversation, "sender": sender, "recipient": recipient,
         "type": "text", "id": identifier, "text": "olá", "created": now, "expires": now + 604_800]
    }

    private func validate(_ object: [String: Any], conversation: String? = nil,
                          allowed: Set<MessageType> = [.text]) throws -> Envelope {
        try ProtocolValidator.envelope(authenticatedData: json(object),
            conversation: conversation ?? self.conversation, expectedSender: sender,
            expectedRecipient: recipient, allowedTypes: allowed, now: now)
    }

    func testInvitationContextAndExpiry() throws {
        XCTAssertEqual(try ProtocolValidator.invitation(authenticatedData: json(invite()), verifiedPrimaryFingerprint: sender, now: now).conversation, conversation)
        XCTAssertThrowsError(try ProtocolValidator.invitation(authenticatedData: json(invite()), verifiedPrimaryFingerprint: recipient, now: now))
        var expired = invite(); expired["expires"] = now
        XCTAssertThrowsError(try ProtocolValidator.invitation(authenticatedData: json(expired), verifiedPrimaryFingerprint: sender, now: now))
        var distant = invite(); distant["expires"] = now + 86_701
        XCTAssertThrowsError(try ProtocolValidator.invitation(authenticatedData: json(distant), verifiedPrimaryFingerprint: sender, now: now))
    }

    func testMessageContextTypeAndRecipient() throws {
        XCTAssertEqual(try validate(message()).text, "olá")
        XCTAssertThrowsError(try validate(message(), conversation: String(repeating: "c", count: 64)))
        XCTAssertThrowsError(try validate(message(), allowed: [.confirm]))
        var wrong = message(); wrong["sender"] = recipient
        XCTAssertThrowsError(try validate(wrong))
        wrong = message(); wrong["recipient"] = sender
        XCTAssertThrowsError(try validate(wrong))
    }

    func testMessageLimitsAndExpiration() throws {
        var value = message(); value["text"] = String(repeating: "é", count: 6_001)
        XCTAssertThrowsError(try validate(value))
        value = message(); value["expires"] = now
        XCTAssertThrowsError(try validate(value))
        value = message(); value["created"] = Int64.max; value["expires"] = Int64.max
        XCTAssertThrowsError(try validate(value))
    }

    func testDuplicateNamesAndInvalidUTF8AreRejected() throws {
        let valid = String(decoding: try json(message()), as: UTF8.self)
        let duplicate = valid.replacingOccurrences(of: "\"v\":1", with: "\"v\":1,\"\\u0076\":1")
        XCTAssertNotEqual(duplicate, valid)
        XCTAssertThrowsError(try ProtocolValidator.envelope(authenticatedData: Data(duplicate.utf8), conversation: conversation, expectedSender: sender, expectedRecipient: recipient, allowedTypes: [.text], now: now))
        XCTAssertThrowsError(try ProtocolValidator.envelope(authenticatedData: Data([0xff]), conversation: conversation, expectedSender: sender, expectedRecipient: recipient, allowedTypes: [.text], now: now))
    }

    func testOnionAndReference() throws {
        XCTAssertTrue(ProtocolValidator.isOnion(onion))
        XCTAssertFalse(ProtocolValidator.isOnion(String(repeating: "a", count: 56) + ".onion"))
        var ack = message(); ack["type"] = "ack"; ack["reference"] = identifier
        XCTAssertNoThrow(try ProtocolValidator.envelope(authenticatedData: json(ack), conversation: conversation, expectedSender: sender, expectedRecipient: recipient, allowedTypes: [.ack], now: now, expectedReference: identifier))
        XCTAssertThrowsError(try ProtocolValidator.envelope(authenticatedData: json(ack), conversation: conversation, expectedSender: sender, expectedRecipient: recipient, allowedTypes: [.ack], now: now, expectedReference: conversation))
    }
}
