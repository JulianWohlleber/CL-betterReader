import SwiftUI

/// Voice, speed and text size — standing in the room the player opens above
/// its own bar, the way the page preview does.
///
/// Not a sheet. These are the settings of the reading, and a sheet covers the
/// one thing they change: a voice you cannot hear against the page, a text
/// size you cannot see set. Here the page stays in view behind the glass and
/// every move shows its effect at once.
struct PlayerSettings: View {
    @ObservedObject var audio: AudioReader
    @Binding var fontSize: Double
    let theme: RamsTheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text("Voice")
                    .panelLabel(theme)
                    .padding(.bottom, Grid.x(1))

                ForEach(Voice.offered(for: audio.language)) { voice in
                    Button {
                        audio.voice = voice
                        audio.preview(voice)
                    } label: {
                        voiceRow(voice)
                    }
                    .buttonStyle(.plain)
                }

                Text("Speed")
                    .panelLabel(theme)
                    .padding(.top, Grid.x(2.5))
                    .padding(.bottom, Grid.x(0.5))

                HStack(spacing: Grid.x(2)) {
                    Slider(value: $audio.rate, in: 0.7...1.4)
                        .tint(theme.inkC)
                    Text(String(format: "%.2f×", audio.rate))
                        .font(.ramsMedium(13))
                        .foregroundStyle(theme.inkC)
                        .monospacedDigit()
                        .frame(width: Grid.x(6), alignment: .trailing)
                }

                Text("Text size")
                    .panelLabel(theme)
                    .padding(.top, Grid.x(2))
                    .padding(.bottom, Grid.x(0.5))

                // The two ends of the slider say what it does, so there is no
                // number to read: you are setting type, and type shows itself.
                HStack(spacing: Grid.x(1.5)) {
                    Text("Aa").font(.rams(12)).foregroundStyle(theme.inkMutedC)
                    Slider(value: $fontSize, in: 15...27, step: 1)
                        .tint(theme.inkC)
                    Text("Aa").font(.rams(21)).foregroundStyle(theme.inkC)
                }

                if let error = audio.engineError {
                    Text(error)
                        .font(.rams(12))
                        .foregroundStyle(theme.accentC)
                        .padding(.top, Grid.x(2))
                }

                Text("Kokoro‑82M · Apache‑2.0 · runs on this device")
                    .panelLabel(theme)
                    .padding(.top, Grid.x(2.5))
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, Grid.x(2))
            .padding(.top, Grid.x(1.75))
            .padding(.bottom, Grid.x(1))
        }
        .scrollIndicators(.never)
    }

    private func voiceRow(_ voice: Voice) -> some View {
        let selected = audio.voice == voice
        return HStack(spacing: Grid.x(1.5)) {
            VStack(alignment: .leading, spacing: 1) {
                Text(voice.title)
                    .font(.ramsMedium(14))
                    .foregroundStyle(selected ? theme.accentC : theme.inkC)
                Text(voice.describedAs)
                    .font(.rams(11))
                    .foregroundStyle(theme.inkMutedC)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            Rectangle()
                .fill(selected ? theme.accentC : .clear)
                .frame(width: 6, height: 6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, Grid.x(0.875))
        .contentShape(Rectangle())
    }
}
