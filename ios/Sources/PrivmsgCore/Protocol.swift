import Foundation

/// Version 1 wire models only. These types do not decrypt, verify signatures,
/// establish identity, persist data, or communicate over Tor.
public enum ProtocolError: Error, Equatable {
    case invalidData
    case invalidContext
    case invalidType
    case invalidExpiration
}

public enum MessageType: String, Codable, CaseIterable {
    case join, joined, confirm, confirmAck = "confirm_ack", text, ack
}

public struct InvitationBody: Decodable {
    public let version: Int
    public let conversation: String
    public let onion: String
    public let fingerprint: String
    public let token: String
    public let expires: Int64

    private enum CodingKeys: String, CodingKey {
        case version = "v", conversation, onion, fingerprint, token, expires
    }
}

public struct Envelope: Decodable {
    public let version: Int
    public let conversation: String
    public let sender: String
    public let recipient: String
    public let type: MessageType
    public let id: String
    public let token: String?
    public let onion: String?
    public let reference: String?
    public let confirmed: Bool?
    public let text: String?
    public let created: Int64?
    public let expires: Int64?

    private enum CodingKeys: String, CodingKey {
        case version = "v", conversation, sender, recipient, type, id
        case token, onion, reference, confirmed, text, created, expires
    }
}

/// Structural checks for bytes which have ALREADY been authenticated by an
/// OpenPGP implementation. This API itself offers no cryptographic guarantee.
/// The caller must reject missing/bad/expired/revoked signatures, validate the
/// signer's primary fingerprint including subkey binding, and, for envelopes,
/// verify successful decryption and integrity before invoking these methods.
public enum ProtocolValidator {
    public static let maxPlaintextBytes = 16_384
    public static let queueAge: Int64 = 7 * 86_400
    public static let deduplicationAge: Int64 = 9 * 86_400
    public static let inviteAge: Int64 = 86_400

    private static func hexadecimal(_ s: String, length: Int, uppercase: Bool) -> Bool {
        let allowed = uppercase ? "0123456789ABCDEF" : "0123456789abcdef"
        return s.utf8.count == length && s.utf8.allSatisfy { allowed.utf8.contains($0) }
    }

    public static func isFingerprint(_ value: String) -> Bool {
        hexadecimal(value, length: 40, uppercase: true) || hexadecimal(value, length: 64, uppercase: true)
    }

    public static func isIdentifier(_ value: String) -> Bool {
        hexadecimal(value, length: 64, uppercase: false)
    }

    /// Matches the Android transport's v3 onion syntax. Tor must additionally
    /// validate the address checksum and version when it opens the connection.
    public static func isOnion(_ value: String) -> Bool {
        let bytes = Array(value.utf8)
        guard bytes.count == 62, Array(bytes.suffix(6)) == Array(".onion".utf8), bytes[55] == 100 else { return false }
        return bytes.prefix(56).allSatisfy { (97...122).contains($0) || (50...55).contains($0) }
    }

    /// `verifiedPrimaryFingerprint` must come from successful verification of
    /// the exact signed bytes against the imported, currently usable key.
    public static func invitation(authenticatedData: Data, verifiedPrimaryFingerprint: String, now: Int64) throws -> InvitationBody {
        let body: InvitationBody = try StrictJSON.decode(InvitationBody.self, from: authenticatedData, limit: 65_536)
        let (latest, overflow) = now.addingReportingOverflow(inviteAge + 300)
        guard body.version == 1, isIdentifier(body.conversation), isIdentifier(body.token),
              isOnion(body.onion), isFingerprint(verifiedPrimaryFingerprint),
              body.fingerprint == verifiedPrimaryFingerprint else { throw ProtocolError.invalidContext }
        guard !overflow, body.expires > now, body.expires <= latest else { throw ProtocolError.invalidExpiration }
        return body
    }

    /// Validate only *after* cryptographic verification, and never use the
    /// returned body without also enforcing the relationship's trust state.
    public static func envelope(authenticatedData: Data, conversation: String,
                                expectedSender: String, expectedRecipient: String,
                                allowedTypes: Set<MessageType>, now: Int64,
                                expectedReference: String? = nil) throws -> Envelope {
        let body: Envelope = try StrictJSON.decode(Envelope.self, from: authenticatedData, limit: maxPlaintextBytes)
        guard body.version == 1, isIdentifier(conversation), body.conversation == conversation,
              isFingerprint(expectedSender), isFingerprint(expectedRecipient),
              body.sender == expectedSender, body.recipient == expectedRecipient,
              isIdentifier(body.id) else { throw ProtocolError.invalidContext }
        guard allowedTypes.contains(body.type) else { throw ProtocolError.invalidType }
        switch body.type {
        case .join:
            guard let token = body.token, isIdentifier(token), let onion = body.onion, isOnion(onion) else { throw ProtocolError.invalidData }
        case .joined, .confirmAck, .ack:
            guard let ref = body.reference, isIdentifier(ref) else { throw ProtocolError.invalidData }
            if let expectedReference = expectedReference, ref != expectedReference { throw ProtocolError.invalidContext }
            if body.type == .confirmAck && body.confirmed == nil { throw ProtocolError.invalidData }
        case .text:
            guard let text = body.text, text.utf8.count <= 12_000,
                  let created = body.created, let expires = body.expires else { throw ProtocolError.invalidData }
            let (deadline, overflow1) = created.addingReportingOverflow(queueAge)
            let (latestCreated, overflow2) = now.addingReportingOverflow(86_400)
            guard !overflow1, !overflow2, created <= latestCreated, expires == deadline, expires > now else { throw ProtocolError.invalidExpiration }
        case .confirm:
            break
        }
        return body
    }
}
