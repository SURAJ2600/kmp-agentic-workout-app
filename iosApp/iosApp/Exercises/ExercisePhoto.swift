// Library photos. AsyncImage can't choose a cache policy, so photos load through their own URLSession whose URLCache
// answers from disk whenever it has the photo (`returnCacheDataElseLoad`): a photo seen once also shows offline.
// That is safe because a media path never changes content (the admin's uploads get new server-made paths).
// The placeholder is always underneath: it shows while loading, offline before the first view, and with no photo.
import Shared
import SwiftUI
import UIKit

enum ExerciseImages {
    static let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.urlCache = URLCache(
            memoryCapacity: 20 * 1024 * 1024,
            diskCapacity: 200 * 1024 * 1024,
            directory: URL.cachesDirectory.appending(path: "exercise-images")
        )
        config.requestCachePolicy = .returnCacheDataElseLoad
        return URLSession(configuration: config)
    }()

    /// Nil on any failure (offline and not cached, not an image): the caller keeps the placeholder.
    static func image(at url: URL) async -> UIImage? {
        guard let (data, response) = try? await session.data(from: url),
              (response as? HTTPURLResponse)?.statusCode ?? 200 < 300
        else { return nil }
        return UIImage(data: data)
    }
}

struct ExercisePhoto: View {
    let url: String?
    /// VoiceOver label; nil when the surrounding element already names the exercise (grid cards).
    var label: String?
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Color.yb.surfaceRaised
            Image(systemName: "photo")
                .font(.title2)
                .foregroundStyle(Color.yb.textSecondary)
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            }
        }
        .clipped()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label.map { Text(verbatim: $0) } ?? Text(verbatim: ""))
        .accessibilityHidden(label == nil)
        .task(id: url) {
            image = nil
            guard let url = url.flatMap(URL.init(string:)) else { return }
            image = await ExerciseImages.image(at: url)
        }
    }
}

/// The split's athlete symbol and hue (SF Symbols, as on the welcome pages); nil for untagged / full body.
enum SplitArt {
    static func symbol(_ split: String?) -> String? {
        switch split {
        case "push": "figure.strengthtraining.traditional"
        case "pull": "figure.rower"
        case "legs": "figure.strengthtraining.functional"
        case "core": "figure.core.training"
        case "cardio": "figure.run"
        default: nil
        }
    }

    static func color(_ split: String?) -> Color? {
        switch split {
        case "push": Color.yb.splitPush
        case "pull": Color.yb.splitPull
        case "legs": Color.yb.splitLegs
        case "core": Color.yb.splitCore
        case "cardio": Color.yb.splitCardio
        default: nil
        }
    }
}

struct SplitSymbol: View {
    let split: String?

    var body: some View {
        if let symbol = SplitArt.symbol(split), let color = SplitArt.color(split) {
            Image(systemName: symbol)
                .foregroundStyle(color)
                .accessibilityHidden(true)
        }
    }
}
