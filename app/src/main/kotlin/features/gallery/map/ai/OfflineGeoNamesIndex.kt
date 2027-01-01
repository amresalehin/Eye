package com.amresalehin.emre.gallery.map

import java.util.Locale
import kotlin.math.floor

/**
 * Compact, 100% offline spatial gazetteer of major global cities, Indian metros/hubs,
 * and iconic landmarks for zero-network forward geocoding, regional disambiguation,
 * reverse geocoding fallback, and offline zero-shot visual geolocation.
 */
object OfflineGeoNamesIndex {

    data class GeoPlaceEntry(
        val name: String,
        val region: String,
        val country: String,
        val latitude: Double,
        val longitude: Double,
        val defaultAccuracyMeters: Double,
        val isLandmark: Boolean = false,
        val aliases: List<String> = emptyList(),
        val zeroShotPrompt: String? = null
    ) {
        val displayName: String
            get() = if (isLandmark) "$name, $region" else if (region.isNotBlank() && !region.equals(name, true)) "$name, $country" else "$name, $country"
    }

    val entries: List<GeoPlaceEntry> = listOf(
        // --- India: Metros, States, Tourist Hubs & Iconic Landmarks ---
        GeoPlaceEntry("Kolkata", "West Bengal", "India", 22.5726, 88.3639, 4_500.0, aliases = listOf("Calcutta", "Ballygunge", "Salt Lake", "New Town Kolkata"), zeroShotPrompt = "a photo of Kolkata city street yellow taxi India"),
        GeoPlaceEntry("Victoria Memorial", "Kolkata", "India", 22.5448, 88.3426, 180.0, isLandmark = true, zeroShotPrompt = "a photo of Victoria Memorial white marble dome Kolkata"),
        GeoPlaceEntry("Howrah Bridge", "Kolkata", "India", 22.5851, 88.3468, 220.0, isLandmark = true, aliases = listOf("Rabindra Setu", "Howrah Junction"), zeroShotPrompt = "a photo of Howrah Bridge cantilever steel bridge Kolkata"),
        GeoPlaceEntry("Dakshineswar Kali Temple", "Kolkata", "India", 22.6547, 88.3575, 200.0, isLandmark = true, aliases = listOf("Dakshineswar")),
        GeoPlaceEntry("New Delhi", "Delhi", "India", 28.6139, 77.2090, 5_000.0, aliases = listOf("Delhi", "NCR", "Connaught Place"), zeroShotPrompt = "a photo of New Delhi India city architecture"),
        GeoPlaceEntry("India Gate", "New Delhi", "India", 28.6129, 77.2295, 180.0, isLandmark = true, zeroShotPrompt = "a photo of India Gate war memorial arch New Delhi"),
        GeoPlaceEntry("Qutub Minar", "New Delhi", "India", 28.5245, 77.1855, 180.0, isLandmark = true, zeroShotPrompt = "a photo of Qutub Minar tall red sandstone minaret Delhi"),
        GeoPlaceEntry("Red Fort", "New Delhi", "India", 28.6562, 77.2410, 220.0, isLandmark = true, aliases = listOf("Lal Qila"), zeroShotPrompt = "a photo of Red Fort Lal Qila sandstone walls Delhi"),
        GeoPlaceEntry("Taj Mahal", "Agra", "India", 27.1751, 78.0421, 160.0, isLandmark = true, zeroShotPrompt = "a photo of Taj Mahal white marble mausoleum Agra"),
        GeoPlaceEntry("Agra", "Uttar Pradesh", "India", 27.1767, 78.0081, 4_000.0),
        GeoPlaceEntry("Mumbai", "Maharashtra", "India", 19.0760, 72.8777, 5_000.0, aliases = listOf("Bombay", "Bandra", "Marine Drive"), zeroShotPrompt = "a photo of Mumbai skyline Marine Drive India"),
        GeoPlaceEntry("Gateway of India", "Mumbai", "India", 18.9220, 72.8347, 160.0, isLandmark = true, zeroShotPrompt = "a photo of Gateway of India arch monument Mumbai"),
        GeoPlaceEntry("Bengaluru", "Karnataka", "India", 12.9716, 77.5946, 5_000.0, aliases = listOf("Bangalore", "Indiranagar", "Koramangala")),
        GeoPlaceEntry("Hyderabad", "Telangana", "India", 17.3850, 78.4867, 5_000.0, aliases = listOf("Secunderabad", "HITEC City")),
        GeoPlaceEntry("Charminar", "Hyderabad", "India", 17.3616, 78.4747, 160.0, isLandmark = true, zeroShotPrompt = "a photo of Charminar four minarets monument Hyderabad"),
        GeoPlaceEntry("Chennai", "Tamil Nadu", "India", 13.0827, 80.2707, 5_000.0, aliases = listOf("Madras", "Marina Beach")),
        GeoPlaceEntry("Pune", "Maharashtra", "India", 18.5204, 73.8567, 4_500.0),
        GeoPlaceEntry("Ahmedabad", "Gujarat", "India", 23.0225, 72.5714, 4_500.0),
        GeoPlaceEntry("Jaipur", "Rajasthan", "India", 26.9124, 75.7873, 4_500.0, aliases = listOf("Pink City")),
        GeoPlaceEntry("Hawa Mahal", "Jaipur", "India", 26.9239, 75.8267, 150.0, isLandmark = true, zeroShotPrompt = "a photo of Hawa Mahal pink sandstone honeycomb palace Jaipur"),
        GeoPlaceEntry("Udaipur", "Rajasthan", "India", 24.5854, 73.7125, 4_000.0),
        GeoPlaceEntry("Jodhpur", "Rajasthan", "India", 26.2389, 73.0243, 4_000.0),
        GeoPlaceEntry("Varanasi", "Uttar Pradesh", "India", 25.3176, 82.9739, 4_000.0, aliases = listOf("Banaras", "Kashi"), zeroShotPrompt = "a photo of Varanasi Ganga ghats boats India"),
        GeoPlaceEntry("Lucknow", "Uttar Pradesh", "India", 26.8467, 80.9462, 4_500.0),
        GeoPlaceEntry("Patna", "Bihar", "India", 25.5941, 85.1376, 4_000.0),
        GeoPlaceEntry("Bhubaneswar", "Odisha", "India", 20.2961, 85.8245, 4_000.0),
        GeoPlaceEntry("Puri", "Odisha", "India", 19.8135, 85.8312, 3_500.0, aliases = listOf("Jagannath Puri")),
        GeoPlaceEntry("Darjeeling", "West Bengal", "India", 27.0410, 88.2663, 3_500.0, zeroShotPrompt = "a photo of Darjeeling tea gardens Himalayan hills India"),
        GeoPlaceEntry("Siliguri", "West Bengal", "India", 26.7271, 88.3953, 4_000.0),
        GeoPlaceEntry("Gangtok", "Sikkim", "India", 27.3389, 88.6065, 3_500.0),
        GeoPlaceEntry("Shillong", "Meghalaya", "India", 25.5788, 91.8933, 3_500.0),
        GeoPlaceEntry("Guwahati", "Assam", "India", 26.1445, 91.7362, 4_000.0),
        GeoPlaceEntry("Goa", "Goa", "India", 15.2993, 74.1240, 8_000.0, aliases = listOf("Panaji", "Calangute", "Baga")),
        GeoPlaceEntry("Kochi", "Kerala", "India", 9.9312, 76.2673, 4_000.0, aliases = listOf("Cochin", "Fort Kochi")),
        GeoPlaceEntry("Thiruvananthapuram", "Kerala", "India", 8.5241, 76.9366, 4_000.0, aliases = listOf("Trivandrum")),
        GeoPlaceEntry("Munnar", "Kerala", "India", 10.0889, 77.0595, 3_500.0),
        GeoPlaceEntry("Shimla", "Himachal Pradesh", "India", 31.1048, 77.1734, 3_500.0),
        GeoPlaceEntry("Manali", "Himachal Pradesh", "India", 32.2432, 77.1892, 3_500.0),
        GeoPlaceEntry("Leh", "Ladakh", "India", 34.1526, 77.5771, 4_000.0, aliases = listOf("Ladakh", "Pangong")),
        GeoPlaceEntry("Srinagar", "Jammu and Kashmir", "India", 34.0837, 74.7973, 4_000.0, aliases = listOf("Dal Lake", "Kashmir")),
        GeoPlaceEntry("Amritsar", "Punjab", "India", 31.6340, 74.8723, 4_000.0),
        GeoPlaceEntry("Golden Temple", "Amritsar", "India", 31.6200, 74.8765, 160.0, isLandmark = true, aliases = listOf("Harmandir Sahib"), zeroShotPrompt = "a photo of Golden Temple Harmandir Sahib Amritsar reflecting pool"),
        GeoPlaceEntry("Chandigarh", "Chandigarh", "India", 30.7333, 76.7794, 4_000.0),
        GeoPlaceEntry("Dehradun", "Uttarakhand", "India", 30.3165, 78.0322, 4_000.0),
        GeoPlaceEntry("Rishikesh", "Uttarakhand", "India", 30.0869, 78.2676, 3_500.0),
        GeoPlaceEntry("Indore", "Madhya Pradesh", "India", 22.7196, 75.8577, 4_000.0),
        GeoPlaceEntry("Bhopal", "Madhya Pradesh", "India", 23.2599, 77.4126, 4_000.0),
        GeoPlaceEntry("Nagpur", "Maharashtra", "India", 21.1458, 79.0882, 4_000.0),
        GeoPlaceEntry("Surat", "Gujarat", "India", 21.1702, 72.8311, 4_000.0),
        GeoPlaceEntry("Visakhapatnam", "Andhra Pradesh", "India", 17.6868, 83.2185, 4_000.0, aliases = listOf("Vizag")),
        GeoPlaceEntry("Coimbatore", "Tamil Nadu", "India", 11.0168, 76.9558, 4_000.0),
        GeoPlaceEntry("Mysuru", "Karnataka", "India", 12.2958, 76.6394, 4_000.0, aliases = listOf("Mysore")),
        GeoPlaceEntry("Ranchi", "Jharkhand", "India", 23.3441, 85.3096, 4_000.0),
        GeoPlaceEntry("Digha", "West Bengal", "India", 21.6266, 87.5074, 3_000.0),
        GeoPlaceEntry("Shantiniketan", "West Bengal", "India", 23.6795, 87.6848, 3_000.0, aliases = listOf("Bolpur")),
        GeoPlaceEntry("Sundarbans", "West Bengal", "India", 21.9497, 89.1833, 12_000.0),

        // --- Asia & Middle East ---
        GeoPlaceEntry("Tokyo", "Tokyo", "Japan", 35.6762, 139.6503, 5_000.0, aliases = listOf("Shibuya", "Shinjuku"), zeroShotPrompt = "a photo of Tokyo street neon signs Japanese kanji"),
        GeoPlaceEntry("Mount Fuji", "Honshu", "Japan", 35.3606, 138.7274, 2_500.0, isLandmark = true, zeroShotPrompt = "a photo of Mount Fuji snow capped volcano Japan"),
        GeoPlaceEntry("Kyoto", "Kyoto", "Japan", 35.0116, 135.7681, 4_500.0, zeroShotPrompt = "a photo of Kyoto traditional wooden temple torii gate Japan"),
        GeoPlaceEntry("Osaka", "Osaka", "Japan", 34.6937, 135.5023, 4_500.0),
        GeoPlaceEntry("Seoul", "Seoul", "South Korea", 37.5665, 126.9780, 5_000.0, zeroShotPrompt = "a photo of Seoul city skyline Korean hangul signs"),
        GeoPlaceEntry("Singapore", "Singapore", "Singapore", 1.3521, 103.8198, 4_500.0),
        GeoPlaceEntry("Marina Bay Sands", "Singapore", "Singapore", 1.2834, 103.8607, 200.0, isLandmark = true, zeroShotPrompt = "a photo of Marina Bay Sands three towers sky park Singapore"),
        GeoPlaceEntry("Bangkok", "Bangkok", "Thailand", 13.7563, 100.5018, 5_000.0),
        GeoPlaceEntry("Kuala Lumpur", "Kuala Lumpur", "Malaysia", 3.1390, 101.6869, 4_500.0),
        GeoPlaceEntry("Petronas Towers", "Kuala Lumpur", "Malaysia", 3.1579, 101.7116, 180.0, isLandmark = true, zeroShotPrompt = "a photo of Petronas Twin Towers skyscraper Kuala Lumpur"),
        GeoPlaceEntry("Dubai", "Dubai", "UAE", 25.2048, 55.2708, 5_000.0),
        GeoPlaceEntry("Burj Khalifa", "Dubai", "UAE", 25.1972, 55.2744, 200.0, isLandmark = true, zeroShotPrompt = "a photo of Burj Khalifa tallest skyscraper spire Dubai"),
        GeoPlaceEntry("Abu Dhabi", "Abu Dhabi", "UAE", 24.4539, 54.3773, 5_000.0),
        GeoPlaceEntry("Doha", "Doha", "Qatar", 25.2854, 51.5310, 4_500.0),
        GeoPlaceEntry("Hong Kong", "Hong Kong", "China", 22.3193, 114.1694, 4_500.0),
        GeoPlaceEntry("Beijing", "Beijing", "China", 39.9042, 116.4074, 5_000.0),
        GeoPlaceEntry("Shanghai", "Shanghai", "China", 31.2304, 121.4737, 5_000.0),
        GeoPlaceEntry("Taipei", "Taipei", "Taiwan", 25.0330, 121.5654, 4_500.0),
        GeoPlaceEntry("Dhaka", "Dhaka", "Bangladesh", 23.8103, 90.4125, 4_500.0),
        GeoPlaceEntry("Kathmandu", "Bagmati", "Nepal", 27.7172, 85.3240, 4_000.0),
        GeoPlaceEntry("Colombo", "Western", "Sri Lanka", 6.9271, 79.8612, 4_000.0),
        GeoPlaceEntry("Bali", "Bali", "Indonesia", -8.4095, 115.1889, 10_000.0, aliases = listOf("Denpasar", "Ubud")),
        GeoPlaceEntry("Jakarta", "Jakarta", "Indonesia", -6.2088, 106.8456, 5_000.0),
        GeoPlaceEntry("Hanoi", "Hanoi", "Vietnam", 21.0278, 105.8342, 4_500.0),
        GeoPlaceEntry("Ho Chi Minh City", "Ho Chi Minh", "Vietnam", 10.8231, 106.6297, 4_500.0, aliases = listOf("Saigon")),
        GeoPlaceEntry("Manila", "Metro Manila", "Philippines", 14.5995, 120.9842, 5_000.0),
        GeoPlaceEntry("Istanbul", "Istanbul", "Turkey", 41.0082, 28.9784, 5_000.0, zeroShotPrompt = "a photo of Istanbul Hagia Sophia mosque domes Bosphorus"),

        // --- Europe ---
        GeoPlaceEntry("London", "England", "United Kingdom", 51.5074, -0.1278, 5_000.0, zeroShotPrompt = "a photo of London red double decker bus street"),
        GeoPlaceEntry("Big Ben", "London", "United Kingdom", 51.5007, -0.1246, 180.0, isLandmark = true, aliases = listOf("Elizabeth Tower", "Westminster"), zeroShotPrompt = "a photo of Big Ben clock tower Palace of Westminster London"),
        GeoPlaceEntry("Tower Bridge", "London", "United Kingdom", 51.5055, -0.0754, 180.0, isLandmark = true, zeroShotPrompt = "a photo of Tower Bridge twin Gothic towers Thames London"),
        GeoPlaceEntry("Paris", "Ile-de-France", "France", 48.8566, 2.3522, 5_000.0, zeroShotPrompt = "a photo of Paris Haussmann apartments boulevard France"),
        GeoPlaceEntry("Eiffel Tower", "Paris", "France", 48.8584, 2.2945, 180.0, isLandmark = true, zeroShotPrompt = "a photo of Eiffel Tower iron lattice tower Paris"),
        GeoPlaceEntry("Rome", "Lazio", "Italy", 41.9028, 12.4964, 4_500.0),
        GeoPlaceEntry("Colosseum", "Rome", "Italy", 41.8902, 12.4922, 160.0, isLandmark = true, zeroShotPrompt = "a photo of Roman Colosseum ancient stone amphitheater Rome"),
        GeoPlaceEntry("Venice", "Veneto", "Italy", 45.4408, 12.3155, 3_500.0, zeroShotPrompt = "a photo of Venice canals gondolas Italian architecture"),
        GeoPlaceEntry("Milan", "Lombardy", "Italy", 45.4642, 9.1900, 4_500.0),
        GeoPlaceEntry("Florence", "Tuscany", "Italy", 43.7696, 11.2558, 3_500.0),
        GeoPlaceEntry("Barcelona", "Catalonia", "Spain", 41.3874, 2.1686, 4_500.0),
        GeoPlaceEntry("Sagrada Familia", "Barcelona", "Spain", 41.4036, 2.1744, 160.0, isLandmark = true, zeroShotPrompt = "a photo of Sagrada Familia basilica spires Barcelona"),
        GeoPlaceEntry("Madrid", "Madrid", "Spain", 40.4168, -3.7038, 4_500.0),
        GeoPlaceEntry("Berlin", "Berlin", "Germany", 52.5200, 13.4050, 5_000.0),
        GeoPlaceEntry("Brandenburg Gate", "Berlin", "Germany", 52.5163, 13.3777, 160.0, isLandmark = true, zeroShotPrompt = "a photo of Brandenburg Gate neoclassical monument Berlin"),
        GeoPlaceEntry("Munich", "Bavaria", "Germany", 48.1351, 11.5820, 4_500.0),
        GeoPlaceEntry("Frankfurt", "Hesse", "Germany", 50.1109, 8.6821, 4_500.0),
        GeoPlaceEntry("Amsterdam", "North Holland", "Netherlands", 52.3676, 4.9041, 4_000.0, zeroShotPrompt = "a photo of Amsterdam canal narrow brick houses bicycles"),
        GeoPlaceEntry("Zurich", "Zurich", "Switzerland", 47.3769, 8.5417, 4_000.0),
        GeoPlaceEntry("Geneva", "Geneva", "Switzerland", 46.2044, 6.1432, 4_000.0),
        GeoPlaceEntry("Vienna", "Vienna", "Austria", 48.2082, 16.3738, 4_500.0),
        GeoPlaceEntry("Prague", "Prague", "Czechia", 50.0755, 14.4378, 4_000.0),
        GeoPlaceEntry("Athens", "Attica", "Greece", 37.9838, 23.7275, 4_500.0),
        GeoPlaceEntry("Acropolis", "Athens", "Greece", 37.9715, 23.7257, 180.0, isLandmark = true, aliases = listOf("Parthenon"), zeroShotPrompt = "a photo of Parthenon Acropolis ancient Greek marble temple Athens"),
        GeoPlaceEntry("Lisbon", "Lisbon", "Portugal", 38.7223, -9.1393, 4_000.0),
        GeoPlaceEntry("Dublin", "Leinster", "Ireland", 53.3498, -6.2603, 4_000.0),
        GeoPlaceEntry("Edinburgh", "Scotland", "United Kingdom", 55.9533, -3.1883, 4_000.0),
        GeoPlaceEntry("Stockholm", "Stockholm", "Sweden", 59.3293, 18.0686, 4_500.0),
        GeoPlaceEntry("Copenhagen", "Capital Region", "Denmark", 55.6761, 12.5683, 4_000.0),
        GeoPlaceEntry("Oslo", "Oslo", "Norway", 59.9139, 10.7522, 4_000.0),
        GeoPlaceEntry("Warsaw", "Masovia", "Poland", 52.2297, 21.0122, 4_500.0),
        GeoPlaceEntry("Budapest", "Budapest", "Hungary", 47.4979, 19.0402, 4_500.0),

        // --- Americas ---
        GeoPlaceEntry("New York", "New York", "USA", 40.7128, -74.0060, 5_000.0, aliases = listOf("NYC", "Manhattan", "Brooklyn"), zeroShotPrompt = "a photo of New York City Manhattan yellow cab skyscrapers"),
        GeoPlaceEntry("Statue of Liberty", "New York", "USA", 40.6892, -74.0445, 180.0, isLandmark = true, zeroShotPrompt = "a photo of Statue of Liberty green copper statue torch New York"),
        GeoPlaceEntry("San Francisco", "California", "USA", 37.7749, -122.4194, 4_500.0),
        GeoPlaceEntry("Golden Gate Bridge", "San Francisco", "USA", 37.8199, -122.4783, 220.0, isLandmark = true, zeroShotPrompt = "a photo of Golden Gate Bridge red orange suspension bridge San Francisco"),
        GeoPlaceEntry("Los Angeles", "California", "USA", 34.0522, -118.2437, 5_000.0, aliases = listOf("LA", "Hollywood")),
        GeoPlaceEntry("Chicago", "Illinois", "USA", 41.8781, -87.6298, 5_000.0),
        GeoPlaceEntry("Seattle", "Washington", "USA", 47.6062, -122.3321, 4_500.0),
        GeoPlaceEntry("Boston", "Massachusetts", "USA", 42.3601, -71.0589, 4_500.0),
        GeoPlaceEntry("Washington DC", "District of Columbia", "USA", 38.9072, -77.0369, 4_500.0, aliases = listOf("Washington D.C.")),
        GeoPlaceEntry("Miami", "Florida", "USA", 25.7617, -80.1918, 4_500.0),
        GeoPlaceEntry("Las Vegas", "Nevada", "USA", 36.1699, -115.1398, 4_500.0),
        GeoPlaceEntry("Austin", "Texas", "USA", 30.2672, -97.7431, 4_500.0),
        GeoPlaceEntry("Toronto", "Ontario", "Canada", 43.6532, -79.3832, 5_000.0),
        GeoPlaceEntry("CN Tower", "Toronto", "Canada", 43.6426, -79.3871, 180.0, isLandmark = true, zeroShotPrompt = "a photo of CN Tower tall concrete needle tower Toronto"),
        GeoPlaceEntry("Vancouver", "British Columbia", "Canada", 49.2827, -123.1207, 4_500.0),
        GeoPlaceEntry("Montreal", "Quebec", "Canada", 45.5017, -73.5673, 4_500.0),
        GeoPlaceEntry("Mexico City", "CDMX", "Mexico", 19.4326, -99.1332, 5_000.0),
        GeoPlaceEntry("Rio de Janeiro", "Rio de Janeiro", "Brazil", -22.9068, -43.1729, 5_000.0),
        GeoPlaceEntry("Christ the Redeemer", "Rio de Janeiro", "Brazil", -22.9519, -43.2105, 180.0, isLandmark = true, zeroShotPrompt = "a photo of Christ the Redeemer statue mountain Rio de Janeiro"),
        GeoPlaceEntry("Sao Paulo", "Sao Paulo", "Brazil", -23.5505, -46.6333, 5_000.0),
        GeoPlaceEntry("Buenos Aires", "Buenos Aires", "Argentina", -34.6037, -58.3816, 5_000.0),

        // --- Oceania & Africa ---
        GeoPlaceEntry("Sydney", "New South Wales", "Australia", -33.8688, 151.2093, 5_000.0),
        GeoPlaceEntry("Sydney Opera House", "Sydney", "Australia", -33.8568, 151.2153, 180.0, isLandmark = true, zeroShotPrompt = "a photo of Sydney Opera House white sail shells harbor Australia"),
        GeoPlaceEntry("Melbourne", "Victoria", "Australia", -37.8136, 144.9631, 5_000.0),
        GeoPlaceEntry("Auckland", "Auckland", "New Zealand", -36.8485, 174.7633, 4_500.0),
        GeoPlaceEntry("Cairo", "Cairo", "Egypt", 30.0444, 31.2357, 5_000.0),
        GeoPlaceEntry("Pyramids of Giza", "Giza", "Egypt", 29.9792, 31.1342, 250.0, isLandmark = true, aliases = listOf("Great Pyramid", "Giza"), zeroShotPrompt = "a photo of Pyramids of Giza ancient desert pyramids Egypt"),
        GeoPlaceEntry("Cape Town", "Western Cape", "South Africa", -33.9249, 18.4241, 4_500.0),
        GeoPlaceEntry("Nairobi", "Nairobi", "Kenya", -1.2921, 36.8219, 4_500.0),
        GeoPlaceEntry("Marrakech", "Marrakech-Safi", "Morocco", 31.6295, -7.9811, 4_000.0)
    )

    // Precomputed normalized name -> list of entries for O(1) exact/alias lookup
    private val byNormalizedKey: Map<String, List<GeoPlaceEntry>> by lazy {
        val map = HashMap<String, MutableList<GeoPlaceEntry>>(entries.size * 2)
        for (e in entries) {
            val keys = buildList {
                add(normalize(e.name))
                e.aliases.forEach { add(normalize(it)) }
            }
            for (k in keys) {
                if (k.isNotEmpty()) {
                    map.getOrPut(k) { ArrayList(2) }.add(e)
                }
            }
        }
        map
    }

    // 2° x 2° spatial grid bucket index for O(1) offline reverse geocoding
    private val spatialGrid: Map<Long, List<GeoPlaceEntry>> by lazy {
        val map = HashMap<Long, MutableList<GeoPlaceEntry>>()
        for (e in entries) {
            val key = gridKey(e.latitude, e.longitude)
            map.getOrPut(key) { ArrayList(4) }.add(e)
        }
        map
    }

    val zeroShotPrototypes: List<GeoPlaceEntry> by lazy {
        entries.filter { !it.zeroShotPrompt.isNullOrBlank() }
    }

    /**
     * 100% offline forward geocoding with optional regional prior disambiguation.
     * Matches exact names, aliases, or multi-word phrases (e.g. "Welcome to Howrah Bridge" -> Howrah Bridge).
     */
    fun findByName(
        query: String,
        priorLat: Double? = null,
        priorLon: Double? = null
    ): GeoPlaceEntry? {
        val norm = normalize(query)
        if (norm.length < 3) return null

        // 1. Direct exact or alias match
        val exact = byNormalizedKey[norm]
        if (!exact.isNullOrEmpty()) {
            return pickBest(exact, priorLat, priorLon)
        }

        // 2. Substring match for longer phrases (e.g., "Trip to Darjeeling 2026" or "Victoria Memorial Hall")
        val matches = entries.filter { entry ->
            val n = normalize(entry.name)
            (n.length >= 4 && containsWordBoundary(norm, n)) ||
                entry.aliases.any { alias ->
                    val a = normalize(alias)
                    a.length >= 4 && containsWordBoundary(norm, a)
                }
        }
        if (matches.isEmpty()) return null

        // Prefer specific landmarks over broad cities, then longest match, then nearest to prior
        val maxLen = matches.maxOf { it.name.length }
        val topMatches = matches.filter { it.isLandmark || it.name.length >= maxLen - 2 }
        return pickBest(topMatches, priorLat, priorLon)
    }

    /**
     * 100% offline reverse geocoding using the 2°×2° spatial grid.
     * Returns the nearest indexed landmark/city within [maxDistanceKm], or null if none is close.
     */
    fun nearestPlace(
        latitude: Double,
        longitude: Double,
        maxDistanceKm: Double = 45.0
    ): GeoPlaceEntry? {
        if (!CustomMapPlace.isValidCoordinate(latitude, longitude)) return null
        val latCell = floor(latitude / 2.0).toInt()
        val lonCell = floor(longitude / 2.0).toInt()
        val maxMeters = maxDistanceKm * 1000.0

        var best: GeoPlaceEntry? = null
        var bestDist = Double.MAX_VALUE

        for (dLat in -1..1) {
            for (dLon in -1..1) {
                val bucket = spatialGrid[packCell(latCell + dLat, lonCell + dLon)] ?: continue
                for (entry in bucket) {
                    val dist = CustomMapPlace.haversineMeters(latitude, longitude, entry.latitude, entry.longitude)
                    // Favor landmarks when within 1.5 km of the photo
                    val effectiveDist = if (entry.isLandmark && dist <= 1_500.0) dist * 0.5 else dist
                    if (dist <= maxMeters && effectiveDist < bestDist) {
                        bestDist = effectiveDist
                        best = entry
                    }
                }
            }
        }
        return best
    }

    private fun pickBest(
        candidates: List<GeoPlaceEntry>,
        priorLat: Double?,
        priorLon: Double?
    ): GeoPlaceEntry {
        if (candidates.size == 1) return candidates.first()
        if (priorLat != null && priorLon != null && CustomMapPlace.isValidCoordinate(priorLat, priorLon)) {
            return candidates.minByOrNull {
                CustomMapPlace.haversineMeters(priorLat, priorLon, it.latitude, it.longitude)
            } ?: candidates.first()
        }
        return candidates.firstOrNull { it.isLandmark } ?: candidates.first()
    }

    private fun normalize(raw: String): String =
        raw.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun containsWordBoundary(haystack: String, needle: String): Boolean {
        val padded = " $haystack "
        return padded.contains(" $needle ")
    }

    private fun gridKey(lat: Double, lon: Double): Long =
        packCell(floor(lat / 2.0).toInt(), floor(lon / 2.0).toInt())

    private fun packCell(latCell: Int, lonCell: Int): Long =
        ((latCell.toLong() and 0xFFFFFFFFL) shl 32) or (lonCell.toLong() and 0xFFFFFFFFL)
}
