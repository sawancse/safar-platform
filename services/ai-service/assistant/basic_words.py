"""Word lists for the free helper (basic.py): what customers call things, in English, Hinglish and Hindi."""

# kind -> (name in English, name in Hindi, words). Longest phrase wins, then the first in the message.
SERVICES: dict[str, tuple[str, str, str]] = {
    "CAKE_DESIGNER": ("cake makers", "केक", "cake, cakes, cake maker, cake designer, baker, bakers, केक, बेकर"),
    "SINGER": ("singers and bands", "सिंगर", "singer, singers, live music, live band, music band, gayak, bhajan singer, "
               "सिंगर, गायक, गायिका"),
    "PANDIT": ("pandits", "पंडित जी", "pandit, pandits, panditji, pandit ji, pundit, purohit, priest, "
               "पंडित, पण्डित, पंडितजी, पुजारी, पुरोहित"),
    "DECORATOR": ("decorators", "डेकोरेटर", "decorator, decorators, decoration, decorations, decor, room decoration, "
                  "balloon decoration, sajawat, डेकोरेटर, डेकोरेशन, सजावट"),
    "STAFF_HIRE": ("event staff", "स्टाफ", "waiter, waiters, event staff, staff, bartender, helpers, वेटर, स्टाफ"),
    "COOK": ("cooks", "कुक", "cook, cooks, chef, chefs, caterer, caterers, catering, rasoiya, halwai, khana banane wala, "
             "कुक, शेफ, रसोइया, हलवाई, कैटरिंग"),
    "APPLIANCE_RENTAL": ("appliance rentals", "किराये के उपकरण", "appliance, appliances, appliance rental, ac on rent, "
                         "ac rental, fridge on rent, cooler on rent, washing machine on rent, tv on rent, "
                         "juice dispenser, juice machine, juice dispenser machine, beverage dispenser, coffee machine, tea urn, "
                         "chafing dish, chafing dishes, tandoor, gas stove, induction, mixer grinder, wet grinder, electric grill, "
                         "जूस मशीन, जूस डिस्पेंसर, तंदूर, गैस चूल्हा"),
    "DRIVER_HIRE": ("drivers", "ड्राइवर", "driver, drivers, chauffeur, ड्राइवर, ड्राईवर"),
    "VENUE": ("venues", "वेन्यू", "venue, venues, banquet, banquets, banquet hall, banquet halls, marriage hall, wedding hall, "
              "party hall, function hall, shaadi hall, lawn, marriage lawn, marriage garden, wedding venue, "
              "वेन्यू, बैंक्वेट, बैंक्वेट हॉल, मैरिज हॉल, शादी हॉल"),
    "TENT_HOUSE": ("tent houses", "टेंट हाउस", "tent, tents, tent house, shamiana, टेंट, टेंट हाउस, टैंट, शामियाना"),
    "PHOTOGRAPHER": ("photographers", "फोटोग्राफर", "photographer, photographers, photography, videographer, photoshoot, "
                     "फोटोग्राफर, फ़ोटोग्राफ़र, फोटोग्राफी"),
    "DJ": ("DJs", "डीजे", "dj, djs, dj sound, डीजे"),
    "MEHENDI": ("mehendi artists", "मेहंदी आर्टिस्ट", "mehendi, mehndi, mehandi, mehendi artist, mehndi artist, henna, "
                "मेहंदी, मेहँदी, मेंहदी"),
    "MAKEUP_ARTIST": ("makeup artists", "मेकअप आर्टिस्ट", "makeup, make up, makeup artist, make up artist, bridal makeup, "
                      "beautician, मेकअप, मेकअप आर्टिस्ट, ब्यूटीशियन"),
    "INTERIOR_DESIGNER": ("interior designers", "इंटीरियर डिज़ाइनर", "interior, interiors, interior design, "
                          "interior designer, interior designers, modular kitchen, इंटीरियर, इंटीरियर डिज़ाइनर"),
    "CARPENTER": ("carpenters", "बढ़ई", "carpenter, carpenters, कारपेंटर, बढ़ई"),
}
STAYS: dict[str, tuple[str, str, str]] = {
    "PG": ("PGs", "पीजी", "pg, pgs, paying guest, पीजी, पी जी"),
    "HOTEL": ("hotels", "होटल", "hotel, hotels, होटल"),
    "HOSTEL": ("hostels", "हॉस्टल", "hostel, hostels, हॉस्टल, छात्रावास"),
    "VILLA": ("villas", "विला", "villa, villas, विला"),
    "RESORT": ("resorts", "रिसॉर्ट", "resort, resorts, रिसॉर्ट, रिज़ॉर्ट"),
    "HOMESTAY": ("homestays", "होमस्टे", "homestay, homestays, home stay, होमस्टे"),
    "GUESTHOUSE": ("guest houses", "गेस्ट हाउस", "guesthouse, guest house, guest houses, गेस्ट हाउस"),
    "FARMSTAY": ("farm stays", "फार्म स्टे", "farmstay, farm stay, farmhouse, farm house, फार्महाउस"),
    "COLIVING": ("co-living homes", "को-लिविंग", "coliving, co living"),
    "APARTMENT": ("apartments", "फ्लैट", "apartment, apartments, flat, flats, bhk, 1bhk, 2bhk, 3bhk, फ्लैट, फ़्लैट, अपार्टमेंट"),
    "COMMERCIAL": ("work spaces", "ऑफिस स्पेस", "coworking, co working, office space, ऑफिस स्पेस"),
}
ANY_STAY = "STAY"
STAY_NAMES = {**{k: v[:2] for k, v in STAYS.items()}, ANY_STAY: ("stays", "रहने की जगह")}

# Used only when nothing above matched: these words also appear in other requests ("cook for a puja").
WEAK: dict[str, str] = {
    "PANDIT": "puja, pooja, havan, satyanarayan katha, griha pravesh, पूजा, हवन, गृह प्रवेश",
    "DECORATOR": "balloon, balloons",
    "SINGER": "band, bhajan, ghazal, भजन",
    "APPLIANCE_RENTAL": "fridge, refrigerator, washing machine, cooler, फ्रिज",
    "CARPENTER": "furniture, फर्नीचर",
    ANY_STAY: "stay, stays, room, rooms, kamra, place to stay, accommodation, house, ghar, rent, rehne ki jagah, "
              "कमरा, कमरे, रूम, घर, ठहरने, रहने",
}

HINGLISH = set("chahiye chaiye chahie kaise kaha kahan mujhe mujhko hume humko kya hai hain karna karo karein kare "
               "mein liye ka ki ke ko nahi nahin mera meri mere paisa paise milega batao bataiye dikhao tak kam "
               "wala wale wali kab kitna kitne shaadi shadi kal parso aaj namaste".split())

# Never part of a place name.
NOT_PLACE = set("""a an and any anyone anywhere around at below best book booking budget by can case cheap city do event family
festival find for from function general good help hi hello how i in is it me month my near need next no of ok okay on online
or our party person people please price evening morning afternoon rent service services show some than thanks that the there this time today tomorrow
tonight town trip under up urgent wedding what when where which with within yes you your area advance hindi english rupees
rs inr per day week night lakh hazar thousand sunday monday tuesday wednesday thursday friday saturday
hai hain ho ka ki ke ko se me mein main par pe tak kam liye chahiye chaiye chahie mujhe hume kya kaise kahan aur ya bhi koi
kal parso aaj shaadi shadi ghar jaldi abhi baad din raat mahine mahina haan nahi accha theek sasta achha
में के का की को से तक पर है हैं हो चाहिए मुझे हमें और या भी कोई कल परसों आज शादी घर दिन रात महीने हाँ नहीं""".split())

# canonical name -> other ways to write it. Stays are stored under the canonical name.
CITIES: dict[str, str] = {
    "Bengaluru": "bangalore, banglore, bengalore, blr, बेंगलुरु, बैंगलोर, बंगलौर", "Hyderabad": "hydrabad, hyd, हैदराबाद",
    "Mumbai": "bombay, मुंबई", "Delhi": "new delhi, dilli, दिल्ली", "Chennai": "madras, चेन्नई",
    "Kolkata": "calcutta, कोलकाता", "Pune": "poona, पुणे", "Ahmedabad": "ahmadabad, अहमदाबाद", "Jaipur": "जयपुर",
    "Lucknow": "लखनऊ", "Varanasi": "banaras, benaras, kashi, वाराणसी, बनारस", "Patna": "पटना", "Goa": "गोवा",
    "Gurugram": "gurgaon, गुरुग्राम, गुड़गांव", "Noida": "नोएडा", "Ghaziabad": "गाज़ियाबाद", "Faridabad": "फरीदाबाद",
    "Indore": "इंदौर", "Bhopal": "भोपाल", "Nagpur": "नागपुर", "Nashik": "nasik, नासिक", "Surat": "सूरत",
    "Vadodara": "baroda, वडोदरा", "Kochi": "cochin, कोच्चि", "Mysuru": "mysore, मैसूर", "Udaipur": "उदयपुर",
    "Jodhpur": "जोधपुर", "Agra": "आगरा", "Kanpur": "कानपुर", "Prayagraj": "allahabad, प्रयागराज, इलाहाबाद",
    "Ranchi": "रांची", "Bhubaneswar": "भुवनेश्वर", "Guwahati": "गुवाहाटी", "Chandigarh": "चंडीगढ़",
    "Dehradun": "देहरादून", "Rishikesh": "ऋषिकेश", "Haridwar": "हरिद्वार", "Shimla": "शिमला", "Manali": "मनाली",
    "Amritsar": "अमृतसर", "Coimbatore": "", "Visakhapatnam": "vizag", "Vijayawada": "", "Mangaluru": "mangalore",
    "Madikeri": "coorg, kodagu", "Alappuzha": "alleppey", "Lonavala": "लोनावला", "Panaji": "panjim", "Anjuna": "",
    "Doddaballapura": "doddaballapur", "Bhiwadi": "", "Supaul": "सुपौल", "Triveniganj": "tribeniganj, त्रिवेणीगंज",
    "Darbhanga": "दरभंगा", "Muzaffarpur": "मुजफ्फरपुर", "Gaya": "गया जी", "Bhagalpur": "भागलपुर", "Purnia": "पूर्णिया",
    "Saharsa": "सहरसा", "Madhepura": "मधेपुरा", "Araria": "अररिया", "Madhubani": "मधुबनी",
}
AREAS: dict[str, str] = {
    "Hyderabad": "Gachibowli, Hitech City, Madhapur, Kondapur, Kukatpally, Banjara Hills, Jubilee Hills, Ameerpet, "
                 "Begumpet, Secunderabad, Miyapur, Manikonda, Uppal",
    "Bengaluru": "HSR Layout, Koramangala, Whitefield, Indiranagar, Marathahalli, Electronic City, BTM Layout, Jayanagar, "
                 "JP Nagar, Hebbal, Bellandur, Sarjapur, Yelahanka, Rajajinagar, Malleshwaram",
    "Mumbai": "Andheri, Bandra, Powai, Borivali, Juhu, Dadar, Goregaon, Malad, Worli",
    "Delhi": "Saket, Dwarka, Rohini, Karol Bagh, Lajpat Nagar, Hauz Khas, Connaught Place, Janakpuri",
    "Pune": "Hinjewadi, Kothrud, Viman Nagar, Koregaon Park, Wakad, Baner",
}
