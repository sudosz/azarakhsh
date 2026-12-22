import SwiftUI

struct WatchContentView: View {
    @EnvironmentObject var session: WatchSession

    private var code: String {
        let preferred = Locale.preferredLanguages.first ?? "fa"
        if preferred.hasPrefix("en") { return "en" }
        if preferred.hasPrefix("tr") { return "tr" }
        return "fa"
    }

    private func text(_ fa: String, _ en: String, _ tr: String) -> String {
        switch code {
        case "en": return en
        case "tr": return tr
        default: return fa
        }
    }

    private func status(at now: Date) -> String {
        if session.status == "FRESH", now.timeIntervalSince1970 - session.updatedAt / 1000 >= 10800 {
            return "STALE"
        }
        return session.status
    }

    private func freshLabel(_ now: Date) -> String {
        switch status(at: now) {
        case "FRESH": return text("به‌روز", "Current", "Güncel")
        case "STALE": return text("به‌روز نیست", "Out of date", "Güncel değil")
        case "EXPIRED": return text("منقضی شده", "Expired", "Süresi doldu")
        case "REVOKED": return text("لغو شده", "Revoked", "İptal edildi")
        default: return text("نامشخص", "Unknown", "Bilinmiyor")
        }
    }

    private func freshColor(_ now: Date) -> Color {
        switch status(at: now) {
        case "FRESH": return .green
        case "STALE", "EXPIRED", "REVOKED": return .orange
        default: return .gray
        }
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 6) {
                        TimelineView(.periodic(from: .now, by: 60)) { context in
                            Circle().fill(freshColor(context.date)).frame(width: 8, height: 8)
                        }
                        Text(text("آذرخش", "Azarakhsh", "Azarakhsh"))
                            .font(.headline)
                        Spacer()
                    }

                    if session.connected {
                        Text(session.summary)
                            .font(.body.weight(.semibold))
                            .fixedSize(horizontal: false, vertical: true)
                        TimelineView(.periodic(from: .now, by: 60)) { context in
                            Text(freshLabel(context.date))
                                .font(.caption)
                                .foregroundStyle(freshColor(context.date))
                        }
                        if session.updatedAt > 0 {
                            TimelineView(.periodic(from: .now, by: 60)) { context in
                                Text(updatedLabel(now: context.date))
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    } else {
                        Text(text("اتصال به آیفون برقرار نیست.", "Not connected to iPhone.", "iPhone bağlantısı yok."))
                            .font(.body)
                        Text(text("برنامه‌ای دریافت نشده است.", "No schedule received yet.", "Henüz program alınmadı."))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
            }
        }
        .preferredColorScheme(.dark)
    }

    private func updatedLabel(now: Date) -> String {
        let minutes = max(0, Int(now.timeIntervalSince1970 - session.updatedAt / 1000.0) / 60)
        if minutes < 1 {
            return text("هم‌اکنون به‌روز شد", "Updated just now", "Az önce güncellendi")
        }
        if minutes < 60 {
            return text("\(minutes) دقیقه پیش به‌روز شد", "Updated \(minutes) min ago", "\(minutes) dk önce güncellendi")
        }
        let hours = minutes / 60
        return text("\(hours) ساعت پیش به‌روز شد", "Updated \(hours) hr ago", "\(hours) sa önce güncellendi")
    }
}
