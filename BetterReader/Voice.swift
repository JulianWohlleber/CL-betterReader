import Foundation

/// The voices the reader offers, in the languages it can read.
///
/// English comes from Kokoro-82M v1.0 (Apache-2.0), where the speaker ids are
/// read from the model's own `speaker2id` metadata rather than guessed. German
/// comes from two Piper models — whole models rather than speakers inside one,
/// so a German voice carries a file name instead of an id.
///
/// Everything runs on the phone. No Apple system voice, no network, no account.
enum Voice: String, CaseIterable, Identifiable {
    case softWoman
    case elderMan
    case youngMan
    case germanWoman
    case germanMan

    var id: String { rawValue }

    /// The language this voice speaks. A book is only offered its own.
    var language: String {
        switch self {
        case .germanWoman, .germanMan: return "de"
        default: return "en-us"
        }
    }

    /// For German: the Piper model to load. English voices live inside Kokoro
    /// and have none.
    var piperModel: String? {
        switch self {
        case .germanWoman: return "de_DE-dii-high"
        case .germanMan:   return "de_DE-thorsten-high"
        default:           return nil
        }
    }

    static func offered(for language: String) -> [Voice] {
        allCases.filter { $0.language == language }
    }

    static func fallback(for language: String) -> Voice {
        offered(for: language).first ?? .softWoman
    }

    /// Kokoro speaker id.
    var speakerID: Int32 {
        switch self {
        case .softWoman: return 3    // af_heart
        case .elderMan:  return 16   // am_michael
        case .youngMan:  return 14   // am_fenrir
        case .germanWoman, .germanMan: return 0   // one speaker per Piper model
        }
    }

    /// The model's own name for the voice, shown as the technical subtitle.
    var modelName: String {
        switch self {
        case .softWoman: return "af_heart"
        case .elderMan:  return "am_michael"
        case .youngMan:  return "am_fenrir"
        case .germanWoman: return "de_DE-dii-high"
        case .germanMan:   return "de_DE-thorsten-high"
        }
    }

    var title: String {
        switch self {
        case .softWoman: return "Clara"
        case .elderMan:  return "Arthur"
        case .youngMan:  return "Ellis"
        case .germanWoman: return "Dii"
        case .germanMan:   return "Thorsten"
        }
    }

    var describedAs: String {
        switch self {
        case .softWoman: return "A woman, soft and even"
        case .elderMan:  return "An older man, strong but gentle"
        case .youngMan:  return "A young man, curious and quiet"
        case .germanWoman: return "Eine Frau, ruhig und klar"
        case .germanMan:   return "Ein Mann, warm und gelassen"
        }
    }

    /// A short line each voice can read so you can hear it before choosing.
    static let sample = "Every good book is a conversation. Please take notes."
    static let germanSample = "Dies ist eine Probe der Stimme. Hören Sie kurz zu."

    var sampleLine: String { language == "de" ? Self.germanSample : Self.sample }

    /// Each voice reads at its own natural pace; nudge them towards one another
    /// so switching voice does not also change the speed of the book.
    var paceCorrection: Float {
        switch self {
        case .softWoman: return 1.00   // 198 wpm
        case .elderMan:  return 1.05   // 185 wpm
        case .youngMan:  return 0.95   // 204 wpm
        case .germanWoman, .germanMan: return 1.00
        }
    }
}
