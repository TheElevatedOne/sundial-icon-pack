"""Which symbol says what an app is, when its own icon is a picture or cannot be found.

RULES: (words in the name of the app, symbol). A phrase counts before a single word, and then the first rule
that fits, so special things stand before general ones.
A word matches whole words; a * at the end matches the beginning of a word. mat: Material Symbols, game: game-icons.net.
"""
import re
import unicodedata

RULES: list[tuple[str, str]] = [
    ("camera, selfie", "mat:photo_camera"),
    # Board, card and puzzle games
    ("chess, schach, ajedrez, xadrez, scacchi", "mat:chess_knight"), ("checkers, draughts, dama", "game:empty-chessboard"),
    ("solitaire*, patience, spider solitaire, freecell, klondike", "mat:playing_cards"), ("poker, blackjack, holdem, hold'em, 21", "game:poker-hand"),
    ("uno, rummy, rummikub, spades, hearts card, euchre, pinochle, gin rummy, belote, tarot, card game, cards", "game:card-random"),
    ("slime", "game:slime"), ("theme park, amusement park, roller coaster, rollercoaster", "mat:attractions"),
    ("slots, slot, casino, jackpot, vegas", "mat:casino"), ("bingo, lotto, lottery, loto", "mat:confirmation_number"),
    ("mahjong, mahjongg, majong", "game:card-exchange"), ("domino, dominoes, dominos game", "game:domino-tiles"),
    ("ludo, parchis, parcheesi, backgammon, yatzy, yahtzee, dice, farkle", "game:perspective-dice-six-faces-random"),
    ("sudoku, nonogram, picross, numbers game, number puzzle, 2048, threes, killer sudoku", "mat:grid_on"),
    ("minesweeper, mines", "game:land-mine"), ("tic tac toe, tictactoe", "game:tic-tac-toe"), ("tetris, block puzzle, blockudoku, blocks, block", "game:cubes"),
    ("jigsaw, puzzle, puzzles, puzzel", "mat:extension"), ("crossword, crosswords, word search, wordscapes, wordle, word, words, scrabble, anagram", "mat:match_word"),
    ("quiz, trivia, millionaire, guess", "mat:quiz"), ("maze, labyrinth", "game:maze"), ("rubik, cube", "game:cube"),
    ("escape, escape room", "mat:door_open"), ("hidden object, hidden objects, detective, mystery, criminal case", "game:magnifying-glass"),
    ("bubble, bubbles", "game:bubbles"), ("candy, sweet, sweets, lollipop, gummy", "game:wrapped-sweet"), ("jewel, jewels, gems, gem, diamond, diamonds, bejeweled", "game:cut-diamond"),
    ("merge", "mat:join_inner"), ("pinball", "game:pinball-flipper"), ("marble, marbles", "game:marbles"), ("ball, balls", "game:marbles"),
    # Sport
    ("football manager, soccer, fifa, dream league, futbol, fussball, footy, premier league, bundesliga, laliga, uefa, champions league", "mat:sports_soccer"),
    ("nfl, american football, touchdown, madden, quarterback", "mat:sports_football"), ("basketball, nba, hoops, dunk", "mat:sports_basketball"),
    ("baseball, mlb, homerun, home run", "mat:sports_baseball"), ("tennis, wimbledon", "mat:sports_tennis"), ("cricket, ipl", "mat:sports_cricket"),
    ("golf, pga", "mat:golf_course"), ("hockey, nhl", "mat:sports_hockey"), ("volleyball", "mat:sports_volleyball"), ("rugby", "mat:sports_rugby"),
    ("badminton", "game:shuttlecock"), ("table tennis, ping pong", "game:ping-pong-bat"), ("bowling", "game:bowling-strike"),
    ("billiards, pool, snooker, 8 ball, 8ball", "game:eight-ball"), ("darts, dart", "game:dart"), ("boxing, ufc, mma, fight, fighter, fighting, kombat, tekken, punch", "mat:sports_mma"),
    ("karate, kung fu, taekwondo, martial arts", "mat:sports_martial_arts"), ("wrestling, wwe", "mat:sports_kabaddi"),
    ("ski, skiing, snowboard", "mat:downhill_skiing"), ("skate, skateboard, true skate", "mat:skateboarding"), ("surf, surfing, surfer, surfers", "mat:surfing"),
    ("football", "mat:sports_soccer"), ("sport, sports, espn", "mat:sports"), ("swim, swimming", "mat:pool"), ("climb, climbing, boulder", "game:mountain-climbing"),
    ("archery, archer, bow, arrow, arrows", "game:high-shot"), ("fishing, fish, angler", "game:fishing-pole"), ("hunting, deer", "game:deer-head"), ("brick, bricks", "game:brick-wall"),
    ("horse, horses, equestrian, pony", "game:horse-head"), ("formula 1, f1, formula", "game:f1-car"), ("bike race, bmx, cycling, bicycle, bike, velo", "mat:directions_bike"),
    ("motogp, moto gp, moto rider, motorcycle, motorbike, motocross", "mat:two_wheeler"), ("run, running, runner, jogging, marathon, 5k", "mat:directions_run"),
    # Driving and machines
    ("race, racing, asphalt, need for speed, drift, drag racing, nascar, rally", "mat:sports_score"), ("truck, trucker, trucks", "mat:local_shipping"),
    ("bus simulator, bus, buses", "mat:directions_bus"), ("taxi, cab", "mat:local_taxi"), ("train simulator, train, trains, railway, railroad, rail, metro, subway", "mat:train"),
    ("tram", "mat:tram"), ("tractor, farming simulator, farming", "mat:agriculture"), ("excavator, construction, builder", "mat:construction"),
    ("car, cars, auto, drive, driving, parking, driver", "mat:directions_car"), ("plane, airplane, flight simulator, pilot, airport, airlines, aviation, flights, flight", "mat:flight"),
    ("helicopter", "game:helicopter"), ("submarine", "game:submarine"), ("ship, ships, warship, warships, boat, sailing", "mat:directions_boat"), ("rocket, space, spaceship, galaxy, universe, nasa", "mat:rocket_launch"),
    ("robot, robots, transformers, mech", "mat:robot_2"), ("tank, tanks, world of tanks", "game:battle-tank"),
    # Fighting and adventure
    ("zombie, zombies, undead, walking dead", "game:shambling-zombie"), ("sniper, shooter, shooting, gun, guns, fps, strike, commando, counter", "mat:point_scan"),
    ("ninja, shinobi", "game:ninja-head"), ("samurai, katana", "game:katana"), ("knight, knights", "game:visored-helm"), ("pirate, pirates", "game:pirate-skull"),
    ("viking, vikings", "game:viking-helmet"), ("dragon, dragons, dragonball", "game:dragon-head"), ("dinosaur, dinosaurs, dino, jurassic, t-rex", "game:dinosaur-rex"),
    ("castle, castles, kingdom, kingdoms, tower defense, tower", "game:castle"), 
    ("hero, heroes, legends, legend, rpg, quest, dungeon, dungeons, sword, swords, warrior, warriors, clash", "mat:swords"),
    ("battle, war, wars, army, soldier, military", "mat:military_tech"), ("magic, wizard, witch, spell, spells", "game:wizard-staff"),
    ("vampire, vampires, dracula", "game:vampire-dracula"), ("ghost, ghosts, horror, scary, haunted, granny", "game:ghost"), ("monster, monsters", "game:horned-reptile"),
    ("alien, aliens, ufo", "game:ufo"), ("stickman, stick", "mat:accessibility_new"), ("superhero, spider, avengers", "game:spider-web"), ("bomb, bombs, bomber", "game:unlit-bomb"),
    ("city, town, simcity, tycoon", "mat:location_city"), ("farm, farmville, harvest, hay, ranch, tractor", "mat:agriculture"), ("island, tropical", "game:island"),
    ("castaway, survival, survive, survivor", "mat:camping"), ("treasure, gold, miner, mining, mine", "game:gold-mine"), ("idle, clicker, tap", "mat:touch_app"),
    # Animals and people
    ("cat, cats, kitty, kitten", "game:cat"), ("dog, dogs, puppy, puppies", "game:sitting-dog"), ("bird, birds, birding", "mat:raven"), ("shark, sharks", "game:shark-jaws"),
    ("bear, bears", "game:bear-head"), ("wolf, wolves", "game:wolf-head"), ("lion", "game:lion"), ("tiger", "game:tiger-head"), ("monkey, ape, kong", "game:monkey"),
    ("snake, snakes, worm, worms, slither", "game:snake"), ("bee, bees", "game:bee"), ("butterfly", "game:butterfly"), ("rabbit, bunny", "game:rabbit"), ("frog", "game:frog"),
    ("fox", "game:fox"), ("unicorn", "game:unicorn"), ("panda", "game:panda"), ("duck, ducks", "game:duck"), ("animal, animals, pet, pets, zoo", "mat:pets"),
    ("baby, babies, pregnancy, pregnant, toddler, newborn", "mat:child_care"), ("kids, children, preschool, kindergarten, toy, toys, toca", "mat:toys_and_games"),
    ("princess, fairy, fairies", "game:crown"), ("wedding, bride, love, dating, romance, date", "mat:favorite"), ("dress, dress up, fashion, clothes, outfit", "mat:apparel"),
    ("makeup, make up, beauty, cosmetics, nail, nails", "mat:health_and_beauty"), ("hair, hairstyle, haircut, salon, barber", "mat:content_cut"), ("spa, massage, relax, relaxing, meditation, meditate, calm, mindfulness, yoga", "mat:self_improvement"),
    # Food
    ("pizza", "mat:local_pizza"), ("burger, burgers, hamburger, mcdonald's, burger king, wendy's", "mat:lunch_dining"), ("ice cream, gelato, icecream", "mat:icecream"),
    ("cake, cakes, bakery, bake, baking, donut, donuts, cookie, cookies", "mat:cake"), ("coffee, cafe, espresso, starbucks", "mat:local_cafe"), ("tea, boba", "mat:emoji_food_beverage"),
    ("beer, brewery, pub", "mat:sports_bar"), ("wine, vivino", "mat:wine_bar"), ("cocktail, cocktails, bar", "mat:local_bar"), ("sushi, ramen, noodles", "mat:ramen_dining"),
    ("recipe, recipes, cooking, cook, chef, kitchen", "mat:skillet"), ("chicken, kfc, chicken wings", "game:chicken-leg"), ("fruit, fruits", "mat:nutrition"), ("restaurant, restaurants, food, eats, eat, delivery food, diner, meal", "mat:restaurant"),
    ("grocery, groceries, supermarket", "mat:grocery"), ("diet, calorie, calories, nutrition, weight, fasting, keto", "mat:monitor_weight"),
    ("king, queen, empire, empires, royal, royale, throne", "game:crown"),
    # Phone and system
    ("calculator, calculadora, rechner, calc", "mat:calculate"), ("alarm, alarms", "mat:alarm"), ("stopwatch, chronometer", "mat:timer"), ("timer, countdown, pomodoro", "mat:hourglass_top"),
    ("clock, watch face, watch faces, world time", "mat:schedule"), ("smartwatch, watch, wear, wearable, band", "mat:watch"), ("calendar, agenda, kalender, planner, schedule", "mat:calendar_month"),
    ("fm radio, radio, radios, fm", "mat:radio"), ("podcast, podcasts", "mat:podcasts"), ("audiobook, audiobooks", "mat:headphones"), ("voice recorder, recorder, sound recorder, voice memos, dictaphone, recording", "mat:mic"),
    ("screen recorder, screenrecorder", "mat:screen_record"), ("screenshot, screen shot", "mat:screenshot_region"), ("phone, dialer, caller, calls, call, telephone, telefon, telefono", "mat:call"),
    ("sms, mms, messages, messaging, message, messenger, texting", "mat:sms"), ("chat, chats, chatting, talk", "mat:chat"), ("contacts, contact, people, address book", "mat:contacts"),
    ("email, mail, e-mail, inbox, webmail", "mat:mail"), ("camera, cam, kamera", "mat:photo_camera"), ("gallery, photos, photo gallery, album, albums, galerie", "mat:photo_library"),
    ("photo editor, collage, photo, picture, pictures, image, images, filters", "mat:imagesmode"), ("video editor, movie maker, video maker, video, videos", "mat:movie_edit"), ("video player, player, media player", "mat:play_circle"),
    ("music player, music, songs, song, mp3", "mat:music_note"), ("movies, movie, cinema, film, films, series", "mat:movie"), ("live tv, tv, television, iptv", "mat:live_tv"), ("remote, remote control", "mat:settings_remote"),
    ("piano, keyboard piano", "mat:piano"), ("guitar, ukulele, tuner, chords, bass", "game:guitar"), ("drum, drums", "game:drum"), ("karaoke, sing, singing", "mat:mic_external_on"), ("dj, mixer, equalizer, sound, audio, volume", "mat:graphic_eq"),
    ("dance, dancing", "mat:nightlife"), ("wallpaper, wallpapers, backgrounds", "mat:wallpaper"), ("theme, themes, icon pack, icons, launcher", "mat:palette"), ("widget, widgets", "mat:widgets"),
    ("browser, internet, web, webview", "mat:language"), ("search", "mat:search"), ("vpn, proxy", "mat:vpn_lock"), ("password, passwords, authenticator, 2fa, otp", "mat:password"), ("antivirus, security, virus, protection, secure, guard", "mat:security"),
    ("applock, app lock, lock, vault, locker", "mat:lock"), ("wifi, wi-fi, hotspot", "mat:wifi"), ("bluetooth", "mat:bluetooth"), ("nfc", "mat:nfc"), ("qr, qr code, barcode, scanner, scan", "mat:qr_code_scanner"),
    ("file manager, files, file, explorer, documents", "mat:folder"), ("pdf, reader pdf, document, docs, word document", "mat:picture_as_pdf"), ("zip, unzip, rar, archiver", "mat:folder_zip"), ("backup, restore", "mat:settings_backup_restore"),
    ("cloud", "mat:cloud"), ("storage, memory, sd card", "mat:hard_drive"), ("cleaner, clean, cache, booster", "mat:mop"), ("battery, charging, charge", "mat:battery_charging_full"), ("torch, flashlight, lantern, linterna", "mat:flashlight_on"), ("compass", "mat:explore"),
    ("level, bubble level, ruler, measure", "mat:straighten"), ("thermometer, temperature", "mat:device_thermostat"), ("weather, forecast, radar, meteo, wetter", "mat:partly_cloudy_day"), ("store, app store, market, apps, appstore", "mat:storefront"),
    ("update, updates, updater, software update", "mat:system_update_alt"), ("settings, setup, setting, configuration", "mat:settings"), ("printer, print", "mat:print"), ("keyboard, tastatur, ime, emoji, gboard", "mat:keyboard"),
    ("translate, translator, translation", "mat:translate"), ("dictionary, dictionaries, thesaurus", "mat:dictionary"), ("notes, note, notepad, memo, notebook, journal, diary", "mat:sticky_note_2"), ("todo, to-do, to do, tasks, task, checklist, reminder, reminders, habit, habits", "mat:checklist"),
    ("shopping list, list, lists", "mat:format_list_bulleted"), ("download, downloads, downloader, downloader", "mat:download"), ("share, transfer, sharing, send", "mat:share"), ("terminal, ssh, shell, console", "mat:terminal"),
    ("code, coding, programming, developer, github, ide", "mat:code"), ("emulator, gameboy, nes, psp, retro", "mat:videogame_asset"), ("speed test, speedtest, speedometer, speed", "mat:speed"), ("find my, find device, tracker, tracking, gps", "mat:my_location"),
    ("maps, map, navigation, navigator, route", "mat:map"), ("help, support, tips, manual, guide", "mat:help"), ("feedback", "mat:feedback"), ("sim toolkit, sim", "mat:sim_card"), ("magnifier, magnifying glass, magnifier", "mat:zoom_in"),
    ("mirror", "mat:cameraswitch"), ("assistant, ai, chatgpt, gpt, ask", "mat:smart_toy"), ("smart home, home control, lights", "mat:home_iot_device"),
    # Life
    ("bank, banking, banca, banque, banco, credit union", "mat:account_balance"), ("wallet, pay, payment, payments, cash", "mat:account_balance_wallet"), ("crypto, bitcoin, btc, ethereum", "mat:currency_bitcoin"), ("coin, coins", "game:two-coins"),
    ("stocks, stock, trading, trade, invest, investing, broker, forex", "mat:trending_up"), ("budget, expense, expenses, money, finance, loan, loans, tax, taxes, savings", "mat:payments"), ("credit card, card", "mat:credit_card"),
    ("insurance", "mat:shield"), ("shop, shopping, store online, fashion store, mall, outlet, deals, coupons, coupon, offers", "mat:shopping_bag"), ("gift, gifts, rewards, reward", "mat:redeem"),
    ("parcel, package, packages, delivery, courier, post, postal, shipping", "mat:package_2"), ("hotel, hotels, booking, hostel", "mat:hotel"), ("travel, trip, trips, tourism, holidays, vacation", "mat:luggage"), ("ticket, tickets", "mat:confirmation_number"),
    ("parking", "mat:local_parking"), ("fuel, gas, petrol, gas station", "mat:local_gas_station"), ("ev, ev charging, electric", "mat:ev_station"), ("transit, bus times, public transport, transport", "mat:commute"),
    ("ride, rides, scooter", "mat:electric_scooter"), ("hike, hiking, trail, trails, outdoor", "mat:hiking"), ("camp, camping", "mat:camping"), ("beach, tide, tides", "mat:beach_access"),
    ("fitness, workout, gym, training, exercise, exercises, muscle, abs, bodybuilding", "mat:fitness_center"), ("steps, step counter, pedometer, walk, walking", "mat:steps"), ("sleep, snore, dream, dreams", "mat:bedtime"),
    ("heart rate, blood pressure, pulse, cardio, heart", "mat:ecg_heart"), ("health, healthcare, clinic, hospital, medical, doctor, doctors", "mat:medical_services"), ("pharmacy, medicine, pill, pills, medication, drugs", "mat:medication"),
    ("dentist, dental, tooth, teeth", "mat:dentistry"), ("covid, corona, vaccine", "mat:coronavirus"), ("period tracker, period calendar, period, ovulation, cycle tracker", "mat:water_drop"), ("water, drink, hydration", "mat:water_drop"),
    ("news, newspaper, times, herald, tribune, zeitung, journal, gazette, press", "mat:newspaper"), ("magazine, comics, comic, manga, anime, webtoon", "mat:auto_stories"), ("books, book, reader, ebook, ebooks, kindle, library, novel, novels", "mat:menu_book"),
    ("bible, biblia, church, prayer, gospel", "mat:church"), ("quran, koran, islam, islamic, muslim, azan, athan, qibla, ramadan", "mat:mosque"), ("hindu, bhagavad, gita, temple", "mat:temple_hindu"), ("torah, jewish, hebrew", "mat:synagogue"), ("buddha, buddhist", "mat:temple_buddhist"),
    ("horoscope, astrology, zodiac, stars, astronomy, star map, stargazing", "mat:star_shine"), ("moon, lunar", "mat:dark_mode"), ("school, university, college, campus, student, education, class, classroom, exam, study", "mat:school"),
    ("draw, drawing, paint, painting, sketch, coloring, colouring, color, colour, art", "mat:brush"),
    ("learn, learning, language, languages, english, spanish, french, german, japanese, korean", "mat:translate"), ("math, maths, mathematics", "mat:function"), ("science, chemistry, physics, periodic table", "mat:science"),
    ("driving test, driving licence, theory test", "mat:directions_car"), ("pixel art, pixel", "mat:grid_view"), ("craft, crafts, diy, minecraft", "mat:deployed_code"),
    ("garden, plant, plants, flower, flowers, gardening", "mat:potted_plant"), ("tree, trees, forest, nature", "mat:forest"), ("house, home, real estate, property, rent, apartment, apartments", "mat:home"), ("furniture, interior, decor, design home, room", "mat:chair"),
    ("tools, toolbox, tool, utility, utilities, repair", "mat:build"), ("job, jobs, career, recruitment, work", "mat:work"), ("meeting, meetings, conference, webinar, zoom", "mat:video_camera_front"), ("team, teams, group, groups, community, social", "mat:groups"),
    ("office, business, invoice, invoices, crm, company", "mat:business_center"), ("government, gov, municipality, council, citizen", "mat:assured_workload"), ("police, emergency, sos, 112, 911", "mat:e911_emergency"), ("fire, firefighter", "mat:local_fire_department"),
    ("law, legal, lawyer", "mat:gavel"), ("vote, election, elections", "mat:how_to_vote"), ("charity, donate, donation", "mat:volunteer_activism"), ("festival, event, events, concert, party", "mat:celebration"), ("christmas, santa, xmas", "mat:featured_seasonal_and_gifts"),
    ("phone cleaner, phone clean, cleaner phone, phone booster", "mat:mop"), ("phone tracker, phone gps, phone finder, phone locator, find my phone, lost phone", "mat:location_on"),
    ("touch my phone, anti theft", "mat:security"), ("phone case", "mat:mobile"), ("phone info, phone information", "mat:mobile_info"), ("phone launcher", "mat:palette"),
    ("phone ringtones, telephone ringtones", "mat:music_note"), ("motorbike, motorcycle, motorcycles, bike stunts, bike stunt", "mat:two_wheeler"),
    ("halloween", "game:pumpkin-lantern"), ("match, matching, match3", "mat:extension"),
]


def plain(text: str) -> str:
    text = unicodedata.normalize("NFKD", text).encode("ascii", "ignore").decode().lower()
    return " " + re.sub(r"[^a-z0-9']+", " ", text).strip() + " "


def _table() -> list[tuple[str, str]]:
    table = []
    for words, symbol in RULES:
        for word in words.split(","):
            word = word.strip()
            if word.endswith("*"):
                table.append((" " + plain(word[:-1]).strip(), symbol))
            elif plain(word).strip():
                table.append((plain(word), symbol))
    return table


# General line drawings that many apps share, and the filled symbol that says the same
SOLID = {f"arctic:{a}": b for a, b in (entry.split(" ") for entry in """wallpapers mat:wallpaper|icon_pack mat:interests|shield mat:shield|
smartwatch mat:watch|launcher mat:home|weather mat:partly_cloudy_day|radio mat:radio|dictionary mat:dictionary|solitaire mat:playing_cards|
emoji_soccer_ball mat:sports_soccer|music mat:music_note|tv mat:live_tv|keyboard mat:keyboard|qr mat:qr_code_scanner|calculator mat:calculate|
camera_pro mat:photo_camera|chess mat:chess_pawn|emoji_cat_face game:cat|book mat:book_2|pizza mat:local_pizza|car_parking mat:directions_car|
widget mat:widgets|heart mat:favorite|mountain_bike_xtreme mat:two_wheeler|bus mat:directions_bus|gallery mat:imagesmode|photoeditor mat:imagesmode|
wallet mat:account_balance_wallet|translate mat:translate|pdf_file mat:picture_as_pdf|calendar_31 mat:calendar_month|camera mat:photo_camera|
compass mat:explore|downloads mat:download|_8_ball_pool game:eight-ball|taxi mat:local_taxi|sniper mat:point_scan|bubble_pop game:bubbles|
poker game:poker-hand|notes mat:sticky_note_2|miremote mat:settings_remote|piano mat:piano|browser mat:language|cleaner mat:cleaning_services|
mediaplayer mat:play_circle|diary mat:menu_book|bank_1 mat:account_balance|golf mat:golf_course|android mat:android|emoji_hamburger mat:lunch_dining|
equalizer mat:graphic_eq|map mat:location_on|basketball mat:sports_basketball|where_is_my_train mat:train|clock mat:schedule|
augmented_reality mat:view_in_ar|emoji_airplane_departure mat:flight|school mat:school|themes_app_icons mat:palette|games mat:videogame_asset|
games_2 mat:sports_esports|simpledraw mat:edit|tank game:battle-tank|minesweeper game:land-mine|mail mat:mail|bike mat:directions_bike|wifi mat:wifi""".replace("\n", "").split("|"))}

# Everyday names of the symbols, for the search
NAMES = dict(entry.split(" ", 1) for entry in """accessibility_new Person|account_balance Bank|account_balance_wallet Wallet|
assured_workload Bank building|auto_stories Open book|battery_charging_full Battery|battle-tank Tank|beach_access Beach umbrella|bear-head Bear|
bedtime Moon|bowling-strike Bowling|build Wrench|business_center Briefcase|calculate Calculator|calendar_month Calendar|cameraswitch Switch camera|
card-exchange Card trick|card-random Card game|casino Dice|chess_knight Chess|chicken-leg Chicken|child_care Baby|confirmation_number Ticket|
content_cut Scissors|coronavirus Virus|currency_bitcoin Bitcoin|cut-diamond Diamond|deer-head Deer|dentistry Tooth|deployed_code Block|
device_thermostat Thermometer|dinosaur-rex Dinosaur|directions_bike Bicycle|directions_boat Boat|directions_bus Bus|directions_car Car|
directions_run Runner|domino-tiles Dominoes|door_open Door|downhill_skiing Skiing|dragon-head Dragon|e911_emergency Emergency|ecg_heart Heartbeat|
electric_scooter Scooter|emoji_food_beverage Tea|empty-chessboard Chessboard|ev_station Charging station|explore Compass|extension Puzzle|
f1-car Racing car|favorite Heart|featured_seasonal_and_gifts Present|fitness_center Dumbbell|flashlight_on Flashlight|flight Plane|folder_zip Archive|
format_list_bulleted List|gavel Hammer|golf_course Golf|graphic_eq Sound waves|grid_on Grid|grid_view Tiles|grocery Groceries|groups People|
health_and_beauty Cosmetics|high-shot Archery|home_iot_device Smart home|horned-reptile Monster|horse-head Horse|hourglass_top Hourglass|
icecream Ice cream|imagesmode Picture|join_inner Merging circles|land-mine Mine|language Globe|live_tv TV|local_bar Cocktail|local_cafe Coffee|
local_fire_department Fire|local_gas_station Fuel|local_pizza Pizza|local_shipping Truck|local_taxi Taxi|location_city City|lunch_dining Burger|
match_word Letters|medical_services First aid|medication Pills|menu_book Book|mic Microphone|mic_external_on Karaoke|military_tech Medal|
monitor_weight Scales|movie Film|movie_edit Film editor|my_location Location|nfc NFC|nightlife Dancing|ninja-head Ninja|nutrition Fruit|
package_2 Parcel|partly_cloudy_day Weather|payments Money|perspective-dice-six-faces-random Dice game|pets Paw|photo_camera Camera|
photo_library Gallery|picture_as_pdf PDF|pinball-flipper Pinball|ping-pong-bat Table tennis|pirate-skull Pirate|play_circle Play|point_scan Crosshair|
pool Swimming|potted_plant Plant|print Printer|pumpkin-lantern Pumpkin|qr_code_scanner QR code|ramen_dining Noodles|redeem Voucher|
restaurant Fork and knife|robot_2 Robot|rocket_launch Rocket|schedule Clock|school Graduation cap|science Flask|screenshot_region Screenshot|
self_improvement Meditation|settings_backup_restore Backup|settings_remote Remote control|shambling-zombie Zombie|shark-jaws Shark|
shopping_bag Shopping|shuttlecock Badminton|sim_card SIM card|sitting-dog Dog|skillet Pan|smart_toy Chatbot|sms Messages|speed Speedometer|
sports Whistle|sports_bar Beer|sports_baseball Baseball|sports_basketball Basketball|sports_cricket Cricket|sports_football American football|
sports_hockey Hockey|sports_kabaddi Wrestling|sports_mma Boxing|sports_score Racing flag|sports_soccer Football|sports_tennis Tennis|star_shine Star|
steps Footsteps|sticky_note_2 Note|storefront Shop|straighten Ruler|system_update_alt Update|temple_hindu Hindu temple|tiger-head Tiger|
touch_app Finger|toys_and_games Toys|trending_up Stocks|two-coins Coins|two_wheeler Motorcycle|ufo UFO|unlit-bomb Bomb|vampire-dracula Vampire|
video_camera_front Video call|videogame_asset Game controller|visored-helm Knight|volunteer_activism Charity|vpn_lock VPN|water_drop Drop|wifi Wi-Fi|
wine_bar Wine|wizard-staff Magic wand|wolf-head Wolf|work Job|wrapped-sweet Sweet|zoom_in Magnifier|interests Shapes|chess_pawn Chess pawn|book_2 Notebook|cleaning_services Broom|sports_esports Gamepad|edit Pencil|location_on Map pin|view_in_ar AR cube|carpenter Saw""".replace("\n", "").split("|"))

# "music player" says more than "player": the longest phrases come first, among equal ones the order above counts
TABLE = sorted(_table(), key=lambda entry: -len(entry[0].split()))


def symbol(name: str) -> str | None:
    """The symbol for a name, or None."""
    text = plain(name)
    return next((sign for word, sign in TABLE if word in text), None)
