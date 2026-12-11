import Foundation

enum APIError: LocalizedError {
    case notConfigured
    case http(Int, String)
    case decoding(String)

    var errorDescription: String? {
        switch self {
        case .notConfigured: return "Set the server address and token in Settings."
        case .http(let code, let msg):
            if code == 401 { return "The server rejected the token. Check it in Settings." }
            if code == 429 { return "OpenDota rate limit reached. Try again in a minute." }
            return msg.isEmpty ? "Server error \(code)" : msg
        case .decoding(let msg): return "Unexpected data from the server: \(msg)"
        }
    }
}

/// Talks to the Ancient backend. All OpenDota data goes through it.
struct APIClient {
    var settings: AppSettings = .shared

    static let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 60
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: config)
    }()

    static let decoder: JSONDecoder = {
        let d = JSONDecoder()
        d.keyDecodingStrategy = .convertFromSnakeCase
        return d
    }()

    func request(_ path: String, query: [URLQueryItem] = [], method: String = "GET") throws -> URLRequest {
        guard let base = settings.baseURL, !settings.token.isEmpty else { throw APIError.notConfigured }
        var comps = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false)
        if !query.isEmpty { comps?.queryItems = query }
        guard let url = comps?.url else { throw APIError.notConfigured }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.setValue("Bearer \(settings.token)", forHTTPHeaderField: "Authorization")
        return req
    }

    func data(_ path: String, query: [URLQueryItem] = [], method: String = "GET") async throws -> Data {
        let req = try request(path, query: query, method: method)
        let (data, resp) = try await Self.session.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else {
            var msg = ""
            if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let e = obj["error"] as? String {
                msg = e
            }
            throw APIError.http(code, msg)
        }
        return data
    }

    func get<T: Decodable>(_ type: T.Type, _ path: String, query: [URLQueryItem] = []) async throws -> T {
        let d = try await data(path, query: query)
        do {
            return try Self.decoder.decode(T.self, from: d)
        } catch {
            throw APIError.decoding(String(describing: error))
        }
    }

    // MARK: Endpoints

    func player(_ id: Int64) async throws -> PlayerResponse {
        try await get(PlayerResponse.self, "api/players/\(id)")
    }

    func matches(_ id: Int64, limit: Int = 30, offset: Int = 0, heroID: Int? = nil) async throws -> [MatchSummary] {
        var q = [URLQueryItem(name: "limit", value: "\(limit)"), URLQueryItem(name: "offset", value: "\(offset)")]
        if let heroID { q.append(URLQueryItem(name: "hero_id", value: "\(heroID)")) }
        return try await get([MatchSummary].self, "api/players/\(id)/matches", query: q)
    }

    func heroStats(_ id: Int64) async throws -> [PlayerHeroStat] {
        try await get([PlayerHeroStat].self, "api/players/\(id)/heroes")
    }

    func match(_ id: Int64, fresh: Bool = false) async throws -> MatchDetail {
        try await get(MatchDetail.self, "api/matches/\(id)",
                      query: fresh ? [URLQueryItem(name: "fresh", value: "1")] : [])
    }

    func requestParse(_ id: Int64) async throws {
        _ = try await data("api/matches/\(id)/parse", method: "POST")
    }

    func constants(_ name: String) async throws -> Data {
        try await data("api/constants/\(name)")
    }

    func voicelines(_ heroName: String) async throws -> VoicelineHero {
        let encoded = heroName.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? heroName
        return try await get(VoicelineHero.self, "api/voicelines/\(encoded)")
    }

    func replayStatus(_ id: Int64) async throws -> ReplayStatus {
        try await get(ReplayStatus.self, "api/replays/\(id)")
    }

    func startReplay(_ id: Int64) async throws -> ReplayStatus {
        let d = try await data("api/replays/\(id)", method: "POST")
        return try Self.decoder.decode(ReplayStatus.self, from: d)
    }

    func replayTimeline(_ id: Int64) async throws -> Data {
        try await data("api/replays/\(id)/timeline")
    }

    /// For analysis endpoints: their keys are camelCase already and metric keys must stay snake_case.
    static let plainDecoder = JSONDecoder()

    private func getPlain<T: Decodable>(_ type: T.Type, _ path: String) async throws -> T {
        let d = try await data(path)
        do {
            return try Self.plainDecoder.decode(T.self, from: d)
        } catch {
            throw APIError.decoding(String(describing: error))
        }
    }

    /// The match analysis. Fails with HTTP 404 when the replay hasn't been downloaded to the server.
    func analysis(_ id: Int64) async throws -> AnalysisReport {
        try await getPlain(AnalysisReport.self, "api/analysis/\(id)")
    }

    /// Prepares a match for analysis (downloads the replay if needed). Poll replayStatus until done.
    func startAnalysis(_ id: Int64) async throws -> ReplayStatus {
        let d = try await data("api/analysis/\(id)", method: "POST")
        return try Self.decoder.decode(ReplayStatus.self, from: d)
    }

    func progress(_ accountID: Int64) async throws -> StatsProgress {
        try await getPlain(StatsProgress.self, "api/players/\(accountID)/progress")
    }

    /// Every hero's weekly pick, win and ban numbers in a rank bracket (STRATZ, via the backend).
    func heroTrends(_ bracket: TrendBracket) async throws -> HeroTrends {
        try await get(HeroTrends.self, "api/trends/heroes", query: [URLQueryItem(name: "bracket", value: bracket.rawValue)])
    }

    /// One hero's trends in every bracket, with item and talent trends for the given bracket.
    func heroTrend(_ heroID: Int, bracket: TrendBracket) async throws -> HeroTrendDetail {
        try await get(HeroTrendDetail.self, "api/trends/heroes/\(heroID)", query: [URLQueryItem(name: "bracket", value: bracket.rawValue)])
    }

    func health() async throws {
        guard let base = settings.baseURL else { throw APIError.notConfigured }
        let (_, resp) = try await Self.session.data(from: base.appendingPathComponent("healthz"))
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard code == 200 else { throw APIError.http(code, "Server not reachable") }
    }
}
