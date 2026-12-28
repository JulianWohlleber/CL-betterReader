import Foundation
import NaturalLanguage

enum SentenceSplitter {

    /// Sentence segmentation using Apple's `NLTokenizer`, which handles
    /// abbreviations, decimals and quotes far better than a naive regex.
    static func splitIntoSentences(_ text: String) -> [String] {
        var results: [String] = []
        let tokenizer = NLTokenizer(unit: .sentence)
        tokenizer.string = text
        tokenizer.enumerateTokens(in: text.startIndex..<text.endIndex) { range, _ in
            let trimmed = text[range].trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.count > 1 { results.append(trimmed) }
            return true
        }
        if results.isEmpty {
            let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty { results = [t] }
        }
        return results
    }
}
