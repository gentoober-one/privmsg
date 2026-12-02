import Foundation

/// JSONSerialization checks the JSON syntax, while this second pass rejects
/// duplicate decoded names at every level and enforces a nesting limit.
/// Neither pass authenticates the input.
enum StrictJSON {
    static func decode<T: Decodable>(_ type: T.Type, from data: Data, limit: Int) throws -> T {
        guard !data.isEmpty, data.count <= limit, String(data: data, encoding: .utf8) != nil else {
            throw ProtocolError.invalidData
        }
        do {
            guard try JSONSerialization.jsonObject(with: data) is [String: Any] else { throw ProtocolError.invalidData }
            var scanner = Scanner(bytes: Array(data))
            try scanner.value(depth: 0)
            scanner.whitespace()
            guard scanner.index == scanner.bytes.count else { throw ProtocolError.invalidData }
            return try JSONDecoder().decode(T.self, from: data)
        } catch {
            throw ProtocolError.invalidData
        }
    }

    private struct Scanner {
        let bytes: [UInt8]
        var index = 0

        mutating func whitespace() {
            while index < bytes.count && [UInt8(9), 10, 13, 32].contains(bytes[index]) { index += 1 }
        }

        mutating func take(_ byte: UInt8) throws {
            whitespace()
            guard index < bytes.count, bytes[index] == byte else { throw ProtocolError.invalidData }
            index += 1
        }

        mutating func string() throws -> String {
            whitespace()
            guard index < bytes.count, bytes[index] == 34 else { throw ProtocolError.invalidData }
            let start = index
            index += 1
            while index < bytes.count {
                let c = bytes[index]
                index += 1
                if c == 34 {
                    return try JSONDecoder().decode(String.self, from: Data(bytes[start..<index]))
                }
                if c == 92 {
                    guard index < bytes.count else { throw ProtocolError.invalidData }
                    index += 1
                }
            }
            throw ProtocolError.invalidData
        }

        mutating func value(depth: Int) throws {
            guard depth <= 16 else { throw ProtocolError.invalidData }
            whitespace()
            guard index < bytes.count else { throw ProtocolError.invalidData }
            switch bytes[index] {
            case 123: // object
                index += 1
                whitespace()
                if index < bytes.count && bytes[index] == 125 { index += 1; return }
                var names = Set<String>()
                while true {
                    let name = try string()
                    guard names.insert(name).inserted else { throw ProtocolError.invalidData }
                    try take(58)
                    try value(depth: depth + 1)
                    whitespace()
                    guard index < bytes.count else { throw ProtocolError.invalidData }
                    if bytes[index] == 125 { index += 1; return }
                    try take(44)
                }
            case 91: // array
                index += 1
                whitespace()
                if index < bytes.count && bytes[index] == 93 { index += 1; return }
                while true {
                    try value(depth: depth + 1)
                    whitespace()
                    guard index < bytes.count else { throw ProtocolError.invalidData }
                    if bytes[index] == 93 { index += 1; return }
                    try take(44)
                }
            case 34:
                _ = try string()
            default:
                let start = index
                while index < bytes.count && ![UInt8(9), 10, 13, 32, 44, 93, 125].contains(bytes[index]) { index += 1 }
                guard index > start else { throw ProtocolError.invalidData }
            }
        }
    }
}
