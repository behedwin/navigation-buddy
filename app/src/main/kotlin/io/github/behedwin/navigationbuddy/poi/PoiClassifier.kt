package io.github.behedwin.navigationbuddy.poi

/**
 * Turns source-specific type hints into a [PoiKind], or null for things not worth telling about
 * (administrative units, hotels, schools, companies, sports clubs...).
 */
object PoiClassifier {
  // Order matters: first match wins.
  private val textRules: List<Pair<Regex, PoiKind?>> = listOf(
    // Skipped: administrative units, businesses and the like.
    r("församling|distrikt|valkrets|kontrakt|\\bstift\\b|pastorat|landskommun|stadsdel|postort|tätortskod") to null,
    r("parish \\(church|electoral|district of|congregation") to null,
    r("domsaga|tingslag|tingsrätt|härad|tidigare kommun|former municipality|\\bköping\\b") to null,
    r("hotell|\\bhotel\\b|vandrarhem|camping|restaurang|restaurant|företag|\\bcompany\\b|\\baktiebolag") to null,
    r("skola|\\bschool\\b|gymnasium|universitet|university|förskola") to null,
    r("idrottsförening|idrottsklubb|fotbollsklubb|ishockeyklubb|sports club|football club|\\barena\\b|arena för|idrottsplats|stadium|bandyhall|ishall|sporthall|travbana|golfbana|skidanläggning") to null,
    r("järnvägsstation|hållplats|railway station|busstation|\\bstation\\b|flygplats|airport") to null,
    r("radioprogram|tv-program|musikgrupp|\\bband\\b|album|\\blåt\\b|\\bsong\\b|\\bfilm\\b|tidning|newspaper|\\bperson\\b|politiker|footballer") to null,
    // History
    r("slottsruin|borgruin|kyrkoruin|klosterruin|\\bruin") to PoiKind.RUIN,
    r("slott|\\bcastle|\\bpalace|\\bborg\\b") to PoiKind.CASTLE,
    r("fornborg|hillfort|bygdeborg") to PoiKind.HILLFORT,
    r("fästning|skans|fortress|\\bfort\\b|befästning") to PoiKind.FORT,
    r("runsten|runristning|rune ?stone") to PoiKind.RUNESTONE,
    r("hällristning|hällmålning|petroglyph|rock carving|rock art") to PoiKind.ROCK_CARVING,
    r("gravfält|gravhög|gravröse|skeppssättning|domarring|burial|barrow|\\bcairn") to PoiKind.BURIAL_GROUND,
    r("slagfält|battlefield|slaget vid|battle of") to PoiKind.BATTLEFIELD,
    r("herrgård|säteri|kungsgård|\\bmanor|\\bestate\\b|gods\\b") to PoiKind.MANOR,
    r("fornlämning|boplats|archaeological") to PoiKind.ARCHAEOLOGICAL_SITE,
    r("minnessten|minnesmärke|monument|staty|statue") to PoiKind.MONUMENT,
    // Churches and museums
    r("kloster|monastery|abbey|convent") to PoiKind.MONASTERY,
    r("kapell|chapel") to PoiKind.CHAPEL,
    r("kyrka|kyrkobyggnad|domkyrka|\\bchurch|cathedral") to PoiKind.CHURCH,
    r("museum|museet|gallery|konsthall|hembygdsgård|gammelgård|friluftsmuseum|samlingarna|\\bsamling\\b") to PoiKind.MUSEUM,
    // Nature
    r("utsikt|viewpoint|lookout|utkikstorn") to PoiKind.VIEWPOINT,
    r("vattenfall|waterfall|\\bfors\\b|forsen") to PoiKind.WATERFALL,
    r("naturreservat|nationalpark|naturvårdsområde|natuvårdsområde|nature reserve|national park") to PoiKind.NATURE_RESERVE,
    r("\\bsjö\\b|sjön\\b|insjö|\\blake\\b|tjärn|\\bfjärd") to PoiKind.LAKE,
    r("vattendrag|\\bälv|\\bå\\b|\\briver\\b|\\bbäck\\b") to PoiKind.RIVER,
    r("\\bberg\\b|fjäll|mountain|\\bhill\\b|\\bkulle\\b|\\btopp\\b") to PoiKind.PEAK,
    r("\\bö\\b|ön\\b|holme|island") to PoiKind.ISLAND,
    r("grotta|\\bcave\\b|rasbrant|\\bklippa|\\bcliff|källa\\b|\\bspring\\b|naturminne") to PoiKind.NATURE_OTHER,
    // Places
    r("\\bstad\\b|\\bcity\\b") to PoiKind.CITY,
    r("tätort|\\btown\\b|centralort") to PoiKind.TOWN,
    r("småort|samhälle|\\bby\\b|\\bvillage|bebyggelse|fäbod|\\bort\\b|locality") to PoiKind.VILLAGE,
    r("socken") to PoiKind.PARISH,
    r("kommun|municipality") to PoiKind.MUNICIPALITY,
  )

  /** `\b` that also works for å, ä, ö on both the JVM and Android. */
  private const val B = "(?:(?<![\\p{L}\\p{N}])(?=[\\p{L}\\p{N}])|(?<=[\\p{L}\\p{N}])(?![\\p{L}\\p{N}]))"

  private fun r(p: String) = Regex(p.replace("\\b", B), RegexOption.IGNORE_CASE)

  private val headSplit = Regex(" (i|in|på|on|at|vid|near|av|of|från|from|nära) ")

  /** "kyrkobyggnad i Rättviks församling" -> "kyrkobyggnad": the type word of a short description. */
  internal fun head(description: String) = description.split(headSplit).first().substringBefore(",").trim()

  private fun match(text: String): Pair<Boolean, PoiKind?> {
    for ((re, kind) in textRules) if (re.containsMatchIn(text)) return true to kind
    return false to null
  }

  /**
   * Wikipedia: short description first, then the title, then the coordinate type from
   * the {{coord}} template. Returns null if the article is about something we skip.
   */
  fun wikipedia(title: String, description: String?, coordType: String?): PoiKind? {
    // "Mora landskommun", "Mora, Sollerö och Venjans tingslag": skipped whatever the description says.
    if (textRules.firstOrNull { it.first.containsMatchIn(title) }?.let { it.second == null } == true) return null
    // "Fu, Mora kommun": the part after the comma only says where it is.
    for (text in listOfNotNull(description?.let(::head), title.substringBefore(", "))) {
      val (hit, kind) = match(text)
      if (hit) return kind
    }
    return when (coordType?.substringBefore('(')) {
      "city" -> PoiKind.TOWN
      "mountain", "pass" -> PoiKind.PEAK
      "waterbody" -> PoiKind.LAKE
      "river" -> PoiKind.RIVER
      "isle" -> PoiKind.ISLAND
      "forest", "glacier" -> PoiKind.NATURE_OTHER
      "landmark" -> PoiKind.LANDMARK
      "adm1st", "adm2nd", "adm3rd" -> PoiKind.MUNICIPALITY
      "edu", "airport", "railwaystation", "event", "country", "state", "satellite" -> null
      else -> PoiKind.LANDMARK
    }
  }

  /** OSM tags (feature nodes, or ways/relations reduced to their centre). Needs a name. */
  fun osm(tags: Map<String, String>): PoiKind? {
    if (tags["name"].isNullOrBlank()) return null
    val historic = tags["historic"]
    val tourism = tags["tourism"]
    val natural = tags["natural"]
    when (historic) {
      null -> Unit
      "castle" -> return if (tags["castle_type"] == "manor") PoiKind.MANOR else PoiKind.CASTLE
      "manor" -> return PoiKind.MANOR
      "ruins" -> return PoiKind.RUIN
      "fort" -> return PoiKind.FORT
      "rune_stone" -> return PoiKind.RUNESTONE
      "archaeological_site" -> return when (tags["site_type"] ?: tags["archaeological_site"]) {
        "fortification", "hillfort" -> PoiKind.HILLFORT
        "petroglyph" -> PoiKind.ROCK_CARVING
        "tumulus", "megalith", "necropolis" -> PoiKind.BURIAL_GROUND
        else -> PoiKind.ARCHAEOLOGICAL_SITE
      }
      "tomb", "grave_yard" -> return PoiKind.BURIAL_GROUND
      "battlefield" -> return PoiKind.BATTLEFIELD
      "monument" -> return PoiKind.MONUMENT
      "memorial" -> return if (tags["memorial"] in setOf("plaque", "stolperstein", "blue_plaque")) null else PoiKind.MEMORIAL
      "church", "chapel", "monastery" -> Unit // Handled below with the religious buildings.
      "milestone", "boundary_stone", "wayside_cross", "wayside_shrine", "district", "building", "house", "yes" -> return null
      else -> return PoiKind.HISTORIC_OTHER
    }
    if (tags["amenity"] == "place_of_worship" || tags["building"] in setOf("church", "cathedral", "chapel") ||
      historic in setOf("church", "chapel", "monastery")
    ) {
      return when {
        historic == "monastery" || tags["amenity"] == "monastery" -> PoiKind.MONASTERY
        tags["building"] == "chapel" || historic == "chapel" || tags["place_of_worship"] == "chapel" -> PoiKind.CHAPEL
        else -> PoiKind.CHURCH
      }
    }
    when (tourism) {
      "museum", "gallery" -> return PoiKind.MUSEUM
      "viewpoint" -> return PoiKind.VIEWPOINT
      "artwork" -> return PoiKind.ARTWORK
      "attraction" -> return PoiKind.ATTRACTION
    }
    when (natural) {
      "peak" -> return PoiKind.PEAK
      "waterfall" -> return PoiKind.WATERFALL
      "water" -> return if (tags["wikidata"] != null) PoiKind.LAKE else null
      "cave_entrance", "cliff", "glacier", "spring", "bay", "cape" -> return PoiKind.NATURE_OTHER
    }
    if (tags["water"] == "lake") return PoiKind.LAKE
    if (tags["building"] in setOf("castle")) return PoiKind.CASTLE
    if (tags["building"] in setOf("manor")) return PoiKind.MANOR
    return when (tags["place"]) {
      "city" -> PoiKind.CITY
      "town" -> PoiKind.TOWN
      "village" -> PoiKind.VILLAGE
      "hamlet" -> PoiKind.HAMLET
      else -> null
    }
  }

  /**
   * Swedish heritage register (K-samsök, Kulturmiljöregistret): the label is the type of remain.
   * Only the types that make a story are kept; the many charcoal pits, quarries and find spots
   * are skipped.
   */
  fun heritage(label: String): PoiKind? {
    val l = label.lowercase()
    return when {
      l.startsWith("gravfält") || l.startsWith("skeppssättning") || l.startsWith("domarring") ||
        l.startsWith("hög") || l == "röse" || l.startsWith("grav ") && !l.contains("uppgift") -> PoiKind.BURIAL_GROUND
      l.startsWith("runristning") || l.startsWith("runsten") -> PoiKind.RUNESTONE
      l.startsWith("hällristning") || l.startsWith("hällmålning") || l.startsWith("bildsten") -> PoiKind.ROCK_CARVING
      l.startsWith("fornborg") || l.startsWith("borg") -> PoiKind.HILLFORT
      l.contains("övrig") -> null
      l.startsWith("befästning") || l.startsWith("skans") -> PoiKind.FORT
      l.startsWith("militär") -> PoiKind.HISTORIC_OTHER
      l.startsWith("kyrkoruin") || l.startsWith("klosterruin") || l.startsWith("borgruin") || l.startsWith("ruin") -> PoiKind.RUIN
      l.startsWith("slagfält") -> PoiKind.BATTLEFIELD
      l.startsWith("labyrint") || l.startsWith("tingsplats") || l.startsWith("avrättningsplats") ||
        l.startsWith("offerplats") || l.startsWith("kultplats") -> PoiKind.ARCHAEOLOGICAL_SITE
      l.contains("med tradition") || l.startsWith("offerkälla") || l.startsWith("sägen") -> PoiKind.TRADITION_SITE
      l.startsWith("minnesmärke") || l.startsWith("minnessten") -> PoiKind.MEMORIAL
      else -> null
    }
  }
}
