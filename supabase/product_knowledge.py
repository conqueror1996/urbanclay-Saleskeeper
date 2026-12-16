"""UrbanClay product knowledge base -> SQL seed for public.product_knowledge.

Sources (14 Dec 2026):
  W = claytile.in product database (Sanity): size, coverage, water absorption, firing, price, finishes, FAQs
  V = claytile.in llms-full "Verified Technical Specifications" and price table
  P = standard installation practice for clay cladding in India (marked as practice, not a product claim)
Empty fields are unknown on purpose: the AI is told to say "I'll confirm" instead of guessing.
Edit the rows any time in Supabase -> Table editor -> product_knowledge.
"""
import json

BRICK_TILE_INSTALL = ("Fixed with polymer-modified tile adhesive (C2 / C2TE) on a sound, cured, plumb cement plaster; "
                      "back-butter each tile. Joints usually 8-10 mm, pointed with cement-sand mortar or ready pointing "
                      "grout, then cleaned. Exterior walls: finish with a breathable silane-siloxane water repellent. "
                      "Can go over existing tile or paint only if the surface is roughened or primed. (P)")
BRICK_TILE_CARE = "Practically zero: occasional water wash; re-apply water repellent on exterior walls every few years. Colour is fired in, does not fade. (W,P)"

ROWS = [
    # ---------------------------------------------------------------- brick wall tiles
    dict(series="Precision Press Smooth", category="Brick wall tiles",
         what_it_is="Machine-pressed terracotta brick tile (cladding slip). Uniform size, sharp edges, smooth face: the clean, modern brick look. Fired at about 1200 C.",
         size_mm="230 x 75 x 18", thickness_mm="18", weight_kg_m2=None, pieces_per_sqft=5, water_absorption="10-11%", firing_c="1200",
         price_low=110, price_high=130, price_unit="per sqft",
         finishes="Red Slit Smooth, Deep Umber, Deep Red, Brown Clay, Sandstone Taupe",
         best_for="Interior and exterior walls, modern elevations, offices, apartments, feature walls where a neat, uniform brick look is wanted.",
         avoid_for="Floors (wall product). Clients who want a rustic, uneven look (offer Handmade instead).",
         installation=BRICK_TILE_INSTALL, maintenance=BRICK_TILE_CARE,
         selling_points="Consistent size makes installation fast and joints neat; only 18 mm thick so no loss of space; real fired clay, not concrete or paint; UV and fire safe.",
         compare_with="Cheaper than Handmade and Wirecut KilnEdge. Choose Textured if they want grip and depth; Handmade if they want character.",
         faq="Thickness added to wall: about 18-20 mm including adhesive. Bathrooms: fine, add water repellent in splash zones.",
         keywords="smooth, precision, pressed, modern, uniform, brick tile, cladding, elevation, wall, deewar, front, brick tile, brick tiles, eent wali tile, int wali tile, cladding tile, wall tile, slip tile, terracotta tile, red tile"),
    dict(series="Precision Press Textured", category="Brick wall tiles",
         what_it_is="Machine-pressed terracotta brick tile with a sand-blasted or wood-bark textured face. Uniform size with more depth and shadow than the smooth series.",
         size_mm=None, thickness_mm=None, weight_kg_m2=None, pieces_per_sqft=None, water_absorption=None, firing_c=None,
         price_low=140, price_high=160, price_unit="per sqft",
         finishes="Sandblast Face, Sandstone Cream, Textured Sandblast Red, Woodbark, Woodbark Texture Linear",
         best_for="Exterior elevations and feature walls that need texture and a weathered, earthy feel with a neat layout.",
         avoid_for="Floors. Very tight budgets (Smooth is cheaper).",
         installation=BRICK_TILE_INSTALL, maintenance=BRICK_TILE_CARE,
         selling_points="Texture hides dust and weathering on exterior walls; uniform size keeps installation simple; Woodbark finishes are a distinctive designer look.",
         compare_with="More texture than Smooth for about Rs 30 more per sq ft; more uniform than Handmade.",
         faq="Size, coverage and absorption: confirm with the office (not listed yet).",
         keywords="textured, sandblast, woodbark, wood bark, texture, rough, brick tile, elevation, exterior, brick tile, brick tiles, cladding tile, wall tile, terracotta tile"),
    dict(series="Handmade Single Tone", category="Brick wall tiles",
         what_it_is="Hand-moulded terracotta brick tile in one solid colour. Every piece has natural creases and soft edges: 'imperfection is the luxury'. Fired at 950-1050 C.",
         size_mm="230 x 70 x 17", thickness_mm="17", weight_kg_m2=None, pieces_per_sqft=5.5, water_absorption="11-12%", firing_c="950-1050",
         price_low=175, price_high=290, price_unit="per sqft",
         finishes="Light Grey, Teracotta Basic Red, Classic Rustic Red, Stock Buff, Orangish Red",
         best_for="Luxury villas, resorts, cafes and restaurants, heritage-style homes, living-room accent walls.",
         avoid_for="Floors. Clients who want perfectly uniform lines (offer Precision Press or Wirecut).",
         installation=BRICK_TILE_INSTALL + " Handmade sizes vary slightly, so keep joints consistent with spacers and let the mason lay a dry pattern first.",
         maintenance=BRICK_TILE_CARE,
         selling_points="Genuine hand-made character that machine tiles cannot copy; colour fired in; premium look for premium projects.",
         compare_with="Single colour version of Handmade; Wild Colors has blended multi-tones. Costlier than Precision Press because it is hand-made.",
         faq="Thickness added: about 17-20 mm. Exterior use: yes, with water repellent.",
         keywords="handmade, hand made, rustic, antique, heritage, villa, resort, cafe, single tone, grey, buff, brick tile, brick tiles, cladding tile, wall tile, haath se bani, desi look"),
    dict(series="Handmade Wild Colors", category="Brick wall tiles",
         what_it_is="Hand-moulded terracotta brick tile in blended dual and multi-tones (smoked, burnt, limestone-washed). Fired at about 1180 C.",
         size_mm="230 x 70 x 18", thickness_mm="18", weight_kg_m2=None, pieces_per_sqft=5.5, water_absorption="10-12%", firing_c="1180",
         price_low=180, price_high=230, price_unit="per sqft",
         finishes="Charcoal Blend, Dark Intense, Smoked Terracotta, Limestone Blend, Artisan Clay, Weathered Limestone, Burnt Sand Red, Davy Burgundy, OrangeRed, Soho Burnished, KilnShade",
         best_for="Statement facades and interiors that need a vintage or industrial look: villas, hospitality, F&B, showrooms. Interior and exterior.",
         avoid_for="Floors. Projects that need one flat colour.",
         installation=BRICK_TILE_INSTALL + " Mix tiles from several boxes while laying so the colour blend spreads evenly.",
         maintenance=BRICK_TILE_CARE,
         selling_points="Largest colour range (11 blends); ages gracefully; looks like reclaimed old brick without the weight or inconsistency.",
         compare_with="More colour variation than Single Tone at a similar price; more character than Wirecut KilnEdge.",
         faq="Thickness added: about 18-20 mm.",
         keywords="wild, dual tone, dualtone, multi colour, multicolor, smoked, burnt, charcoal, limestone, burgundy, vintage, industrial, reclaimed, brick tile, brick tiles, cladding tile, wall tile, mixed colour, shaded"),
    dict(series="Wirecut KilnEdge", category="Brick wall tiles",
         what_it_is="Wirecut brick tile: clay is extruded and cut with wire, giving crisp edges and a slightly textured or drag-face surface. The classic exposed-wirecut-brick look as a thin tile.",
         size_mm=None, thickness_mm="15-20", weight_kg_m2=None, pieces_per_sqft=None, water_absorption=None, firing_c=None,
         price_low=150, price_high=195, price_unit="per sqft",
         finishes="HeritageRed, SoftTone, Mineral Bloom, Suspicious Red, Golden Yellow, Smoke Gray, Beige; Drag Face: Brown Drag Face, RedCrown",
         best_for="Exposed-brick elevations, compound walls, offices, schools, institutional and modern Indian architecture; interior feature walls.",
         avoid_for="Floors.",
         installation=BRICK_TILE_INSTALL, maintenance=BRICK_TILE_CARE,
         selling_points="Exact wirecut-brick look of an exposed brick wall at 15-20 mm thickness, so no extra load or wall thickness; sharp lines; drag-face options add texture.",
         compare_with="Thin-tile version of Elevation (full) bricks: choose KilnEdge for cladding existing walls, Elevation Bricks when building a new exposed wall.",
         faq="Size, coverage and absorption: confirm with the office (not listed yet).",
         keywords="wirecut, wire cut, kilnedge, exposed brick look, drag face, red brick, jaali wall, compound wall, office, institutional, brick tile, brick tiles, exposed brick tile, cladding tile, wall tile, eent wali tile"),
    dict(series="Handmade Linear", category="Brick wall tiles",
         what_it_is="Long, slim hand-moulded brick tile (300 x 55 mm) in dual-tone shades. The Roman / linear brick look popular in contemporary architecture. Fired at about 1150 C.",
         size_mm="300 x 55 x 18", thickness_mm="18", weight_kg_m2=None, pieces_per_sqft=6, water_absorption="11-12%", firing_c="1150",
         price_low=None, price_high=None, price_unit="per sqft",
         finishes="Raw Depth Linear, Antique Beige Linear, Naked Burnt Linear, Sun Burnt Linear, Sahara Linear",
         best_for="Contemporary facades, horizontal-line elevations, lobbies, restaurants, feature walls. Interior and exterior.",
         avoid_for="Floors.",
         installation=BRICK_TILE_INSTALL + " Usually laid in stretcher bond with thin horizontal joints to stress the long lines.",
         maintenance=BRICK_TILE_CARE,
         selling_points="Long slim format makes walls look wider and more modern; hand-made texture.",
         compare_with="Linear format vs the standard 230 mm brick of other series.",
         faq="Price: on request; confirm with the office.",
         keywords="linear, long, slim, roman, horizontal, contemporary, sahara, beige"),
    # ---------------------------------------------------------------- flexible
    dict(series="Flexible Brick Tile", category="Flexible brick tiles",
         what_it_is="3 mm thin, flexible clay-based brick-look tile that bends. Fixed with tile adhesive; no anchors.",
         size_mm=None, thickness_mm="3", weight_kg_m2="6-8", pieces_per_sqft=None, water_absorption=None, firing_c=None,
         price_low=85, price_high=150, price_unit="per sqft",
         finishes="MultiYellow, Classic DualTone, Crimson Yellow, Classic MultiTone, GrayStone, DualGray, ClassicRed, TeracottaRed",
         best_for="Round columns and curved walls (down to about 30 cm radius), renovation over existing tiles or old walls, high-rise and old buildings where weight matters, quick interior makeovers.",
         avoid_for="Floors and heavy-impact areas. Clients who want the depth of real 18 mm brick joints.",
         installation="Polymer-modified tile adhesive (C2TE) on a smooth, sound surface; no anchors needed. Bends around columns down to about 30 cm radius. (V)",
         maintenance="Water wash; no painting. (V)",
         selling_points="90% lighter than full brick (6-8 kg/m2); wraps columns and curves; fast install; A1 non-combustible (V).",
         compare_with="Lightest option. For straight walls where depth matters, Precision Press or Handmade tiles look more solid.",
         faq="Price: shown 'on request' on the website; website comparison table says Rs 85-150 per sq ft.",
         keywords="flexible, flexi, bend, curve, curved, round, column, pillar, khamba, gol, lightweight, light weight, renovation, over tiles, soft tile, mud tile, patla tile, thin tile, 3mm"),
    # ---------------------------------------------------------------- full bricks
    dict(series="Elevation Bricks", category="Exposed bricks (full bricks)",
         what_it_is="Full-size kiln-fired exposed bricks for building walls that are left unplastered. Fired at about 1150 C.",
         size_mm="230 x 105 x 75 (as listed: 230 x 75 x 105)", thickness_mm="75", weight_kg_m2=None, pieces_per_sqft=11, water_absorption="10-12%", firing_c="1150",
         price_low=22, price_high=29, price_unit="per piece",
         finishes="HP-10 Structural Brick, AirBrick II Ventilated Series, AirBrick Ventilated Series, Signature Extruded Classic",
         best_for="New exposed-brick (unplastered) house exteriors and interiors, load-bearing or infill walls, partitions, compound and boundary walls, gate pillars and square columns, brick jaali / honeycomb / rat-trap bond walls (AirBrick ventilated series), garden walls, planters, BBQ and outdoor kitchens, schools, offices, campuses.",
         avoid_for="Cladding an existing plastered wall (use Wirecut KilnEdge or brick tiles instead: far lighter, no wall thickness).",
         installation="Laid in cement mortar like normal brickwork; 8-10 mm recessed or flush joints look best. Exterior: breathable silane-siloxane sealer to keep dust and water out. (W)",
         maintenance="Sealer every few years on exterior; otherwise none. Colour is fired in and UV-stable. (W)",
         selling_points="Structural and decorative in one: no plaster or paint ever; ventilated AirBrick options for screens.",
         compare_with="Full brick vs brick tile: Elevation Bricks build the wall; brick tiles only face an existing wall.",
         faq="Coverage 11 bricks per sq ft of wall face for a 9-inch (230 mm) wall. Price is per brick.",
         keywords="exposed brick, full brick, eent, int, ent, wirecut brick, load bearing, masonry, compound wall, boundary wall, airbrick, structural, 9 inch wall, bricks, eent, eenth, red bricks, lal eent, exposed bricks"),
    dict(series="Capsule Brick", category="Custom collection",
         what_it_is="Small antique-collection special-shape clay brick with rounded capsule and arc profiles, for decorative relief walls.",
         size_mm="195 x 60 x 50", thickness_mm="50", weight_kg_m2=None, pieces_per_sqft=7, water_absorption="8-10%", firing_c=None,
         price_low=28, price_high=35, price_unit="per piece",
         finishes="Capsule Brick (Red), Arc Brick (Red)",
         best_for="Exterior feature walls, curved or patterned relief facades, boutique and hospitality projects.",
         avoid_for="Large plain walls on a tight budget.",
         installation="Laid in mortar or fixed as a 3D cladding pattern; plan the pattern with the architect first. (P)",
         maintenance="Water wash; water repellent on exterior. (P)",
         selling_points="Unusual 3D shapes give shadow and movement on a facade; low water absorption (8-10%).",
         compare_with="More sculptural than flat brick tiles.",
         faq="Price is per piece; about 7 pieces per sq ft.",
         keywords="capsule, arc, antique, special shape, 3d, relief, pattern, custom"),
    # ---------------------------------------------------------------- jali
    dict(series="Clay Breeze Blocks", category="Terracotta jali (breeze blocks)",
         what_it_is="Terracotta jaali blocks: perforated clay blocks stacked into screens that let air and light through while blocking direct sun. Non-load-bearing.",
         size_mm="205 x 205 x 60", thickness_mm="60", weight_kg_m2="20-40", pieces_per_sqft=2.5, water_absorption="14-15%", firing_c="800-900",
         price_low=40, price_high=90, price_unit="per piece",
         finishes="Clay Amber, Clay Edan, Clay Star, Orco, Clay Sapphire, Axis Grid, Floral",
         best_for="Ventilation and privacy screens, staircase and lift walls, boundary walls, parking, balconies, courtyards, partitions. Interior and exterior.",
         avoid_for="Load-bearing walls: must sit inside an RCC or steel frame.",
         installation="Stacked with cement mortar inside a structural frame; add reinforcement bars every few courses for tall or long screens. (W,P)",
         maintenance="Low-pressure water wash; soft nylon brush for dust in the grooves. (W)",
         selling_points="45-55% open area for airflow while cutting direct sun; website states 4-7 C cooler indoors; traditional Indian look.",
         compare_with="Clay jali (natural terracotta, more traditional) vs Concrete Breeze Block (cement, grey, Rs 50 per piece).",
         faq="About 2.5 blocks per sq ft. Price is per block.",
         keywords="jali, jaali, jaly, breeze block, screen, ventilation, hawa, privacy, staircase, partition, boundary, parking, perforated"),
    dict(series="Concrete Breeze Block", category="Cement jali (breeze blocks)",
         what_it_is="Cement (concrete) jaali blocks in modern patterns for screens and partitions. Not clay.",
         size_mm="200 x 200 x 60", thickness_mm="60", weight_kg_m2=None, pieces_per_sqft=2.5, water_absorption=None, firing_c=None,
         price_low=50, price_high=50, price_unit="per piece",
         finishes="AeroLeaf, Orbit, Slice, Petal, Swastik",
         best_for="Modern grey or painted screens, boundary walls, parking, terraces. Interior and exterior.",
         avoid_for="Load-bearing walls. Clients who specifically want terracotta (offer Clay Breeze Blocks).",
         installation="Stacked with cement mortar inside a structural frame; reinforce tall screens. (P)",
         maintenance="Water wash; can be painted. (P)",
         selling_points="Bold modern patterns; can be painted any colour.",
         compare_with="Cement version of the clay jali.",
         faq="About 2.5 blocks per sq ft. Rs 50 per block.",
         keywords="concrete jali, cement jali, cement jaali, grey jali, breeze block, swastik, petal, orbit"),
    # ---------------------------------------------------------------- panels
    dict(series="Facade Panel", category="Terracotta facade panels",
         what_it_is="Large-format extruded terracotta panels hung dry on an aluminium rail system with a ventilated air gap (rainscreen facade). Very low water absorption.",
         size_mm="300 x 600 x 18 (larger formats up to 1200 x 600 possible)", thickness_mm="18-30", weight_kg_m2="20-45", pieces_per_sqft=0.5, water_absorption="4-5%", firing_c=None,
         price_low=350, price_high=800, price_unit="per sqft",
         finishes="Brown, Light Red, Dark Red",
         best_for="High-rise and commercial facades, IT parks, hospitals, institutions, LEED / IGBC / GRIHA projects. Exterior only.",
         avoid_for="Small residential walls on a budget (brick tiles are far cheaper). Interiors.",
         installation="Dry cladding on an aluminium 6063-T5 sub-frame with clips and a 40-60 mm ventilated air cavity; wind load engineered per IS 875 Part 3; needs facade drawings and a trained installer. (V)",
         maintenance="None; any single panel can be replaced without opening the facade. (W)",
         selling_points="A1 non-combustible; ventilated cavity cuts heat gain; no adhesive failure risk on tall buildings; earns green-building credits.",
         compare_with="System price includes sub-frame work; compare with ACP, stone and HPL on life cost and fire safety.",
         faq="Price on request (website table: Rs 350-800 per sq ft depending on format and sub-frame).",
         keywords="facade panel, rainscreen, ventilated facade, high rise, commercial, panel, cladding system, aluminium, acp alternative, leed, igbc, griha"),
    # ---------------------------------------------------------------- ceiling, roof, floor
    dict(series="Designer Clay Ceiling", category="Ceiling tiles",
         what_it_is="Decorative pressed-clay ceiling tiles with relief patterns, laid on sloping or flat roofs from inside (the traditional clay ceiling below Mangalore roofs) or as false-ceiling cladding.",
         size_mm="300 x 200 x 18", thickness_mm="18", weight_kg_m2=None, pieces_per_sqft=1.5, water_absorption="13-14%", firing_c="800-900",
         price_low=48, price_high=48, price_unit="per piece",  # owner-confirmed 15 Dec 2026 (quoted Rs 48 / piece)
         finishes="Rope, HoneyComb, Diamond, Woven, Ornate, Floral, Flower, Intricate, KalpVriksh, Plain",
         best_for="Ceiling under a sloping Mangalore-tiled roof (laid on rafters/battens, roof tiles on top); under an RCC slab (adhesive or ceiling frame); false-ceiling feature panels in living rooms, cafes, restaurants, hotel lobbies; covered verandahs, porches, sit-outs and balconies. Kerala / Goa / Konkan homes, farmhouses, resorts.",
         avoid_for="Bathrooms, kitchens over the cooking area, pools, saunas, anywhere open to rain (porous clay stains and gets mould). Walls and floors (not made for them).",
         installation="Standard method (IS 2858 / IS 1464): ceiling tiles are laid on the reepers (battens) of the sloping roof frame, wooden or steel, pattern facing down into the room and flush with the underside of the reepers. Mangalore roof tiles are then laid on top of the ceiling tiles, with or without mortar. Modern homes often use a fabricated steel frame with steel reepers. Spacing of reepers must suit the 12 x 8 inch tile, so tell the fabricator the tile size before he builds the frame. Under a flat RCC slab or as a false-ceiling feature: fixed to a backing board / frame; the installer must confirm the fixing.",
         maintenance="Dust off occasionally. (P)",
         selling_points="Makes the roof look finished and beautiful from inside (no bare battens or tile undersides) and keeps rooms cooler: clay ceiling layer + air gap + clay roof tiles. 10 relief patterns. Classic Kerala / Goa / Konkan look.",
         compare_with="Pairs with Mangalore roof tiles.",
         faq="Rs 48 per tile (12 x 8 inch, 300 x 200 mm) plus GST; about 1.5 tiles per sq ft, so roughly Rs 72 per sq ft.",
         keywords="ceiling, chhat, false ceiling, roof ceiling, pattern, kerala, goa, farmhouse, sloping roof"),
    dict(series="Mangalore Pressed", category="Roof tiles",
         what_it_is="Traditional pressed clay Mangalore roof tiles (interlocking), for sloping roofs. Fired at 700-800 C.",
         size_mm="405 x 250 x 25", thickness_mm="25", weight_kg_m2=None, pieces_per_sqft=1.5, water_absorption="13-14%", firing_c="700-800",
         price_low=45, price_high=50, price_unit="per piece",
         finishes="Mangalore Roof Tile, Mangalore Roof Tile (Penta), Clay Roofing Tile",
         best_for="Sloping roofs of homes, villas, farmhouses and resort cottages; over a waterproofed sloping RCC slab (Kerala / Goa style); porches, gazebos, car-parking sheds, pergolas and garden canopies; temples and heritage restoration.",
         avoid_for="Flat or nearly flat roofs (water backs up; needs a slope of at least about 22 degrees). Using tiles as the only waterproofing on an RCC slab (waterproof the slab first). Walls and floors.",
         installation="Laid on a sloping steel or wooden frame (purlins and battens) with overlap; ridge tiles on top. (P)",
         maintenance="Replace a broken tile individually; clean gutters. (P)",
         selling_points="Keeps rooms cooler than metal sheets; classic Indian look; shipped palletised across India.",
         compare_with="Combine with Designer Clay Ceiling tiles below.",
         faq="Price is per tile; about 1.5 tiles per sq ft of roof.",
         keywords="roof, roof tile, mangalore, khapre, kaul, kavelu, naliya, sloping roof, chhappar, kaul, khapra, roof tile, roofing"),
    dict(series="Pressed Floor Tile", category="Floor tiles",
         what_it_is="Pressed terracotta floor tile, 300 x 300 mm. Natural earthy grip.",
         size_mm="300 x 300 x 15", thickness_mm="15", weight_kg_m2=None, pieces_per_sqft=1, water_absorption="12-13%", firing_c="800-900",
         price_low=70, price_high=80, price_unit="per piece",
         finishes="Terracotta, Yellow, Beige, Brown",
         best_for="Indoor floors: living areas, verandahs, farmhouses, cafes, courtyards under cover.",
         avoid_for="Uncovered outdoor areas with standing water unless sealed.",
         installation="Laid on a cement bed or with tile adhesive; seal with a penetrating sealer before and after grouting so grout does not stain the clay. (P)",
         maintenance="Mop with plain water or mild cleaner; re-seal periodically. (P)",
         selling_points="Natural grip (website states about R10); warm earthy floors.",
         compare_with="Square format; Hexagonal floor tile for a patterned look.",
         faq="About 1 tile per sq ft, so the price per tile is about the price per sq ft.",
         keywords="floor, flooring, farsh, floor tile, terracotta floor, verandah, courtyard, square"),
    dict(series="Hexagonal Clay Floor Tile", category="Floor tiles",
         what_it_is="Hexagon-shaped terracotta floor tile.",
         size_mm=None, thickness_mm=None, weight_kg_m2=None, pieces_per_sqft=None, water_absorption=None, firing_c=None,
         price_low=50, price_high=70, price_unit="per piece",
         finishes="Yellow, Red, Brown",
         best_for="Patterned floors in cafes, verandahs, courtyards and heritage-style homes.",
         avoid_for="Uncovered wet outdoor areas unless sealed.",
         installation="As Pressed Floor Tile: cement bed or adhesive, seal before grouting. (P)",
         maintenance="Mop; re-seal periodically. (P)",
         selling_points="Hexagon pattern gives a designer, heritage feel.",
         compare_with="Patterned alternative to the square Pressed Floor Tile.",
         faq="Size and pieces per sq ft: confirm with the office.",
         keywords="hexagon, hexagonal, hex, floor, pattern floor, farsh"),
]


# ---------------------------------------------------------------------------------------------------------
# Training pass, 16 Dec 2026: quantity maths + installation checked against standards and manufacturer guides.
#  Q = calculated: pieces per sq ft = 92,903 mm2 / ((length + joint) x (height + joint)), standard joint shown.
#  S = source: IS 2858 / IS 1464 (Mangalore roof + ceiling tiles), roof calculator 15 Mangalore tiles per m2,
#      brick-slip / facade-tile adhesive guides (Mapei double-buttering, 10 mm spacer + pointing),
#      breeze-block guides (soak, rebar every 2nd-3rd course, max ~6 ft without engineering),
#      terracotta rainscreen guides (aluminium rails + clips), terracotta floor guides (mortar bed, sealing, 10% extra).
# ---------------------------------------------------------------------------------------------------------
TILE_HOW_MUCH = ("HOW MUCH: wall area (width x height in ft, minus doors/windows) x {pcs} pieces per sq ft "
                 "({size} mm with 10 mm joints) + 5% for cuts and breakage. Priced per sq ft, so quote on area.")
BRICK_TILE_INSTALL_V2 = (
    "1) Wall must be cement-plastered, cured and true; on exteriors use rough plaster so the adhesive grips (our team's rule). "
    "2) Fix with polymer-modified tile adhesive (C2 / C2TE for exteriors) spread with a notched trowel; back-butter each tile "
    "(double-buttering is the recommended facade method). "
    "3) Keep 10 mm joints with spacers, start from the bottom row with a level line. "
    "4) After the adhesive sets, fill joints with pointing mortar or ready pointing grout using a pointing gun/bag, at least "
    "10 mm deep, and tool them when thumb-print hard. Wipe smears off the tile face immediately. "
    "5) Exterior: breathable silane-siloxane water repellent after curing. "
    "Adds about 20-25 mm to the wall (tile + adhesive). Any experienced tile mason can do it.")
TRAINING = {
    "Precision Press Smooth": dict(pieces_per_sqft=4.6, installation=BRICK_TILE_INSTALL_V2,
        faq=TILE_HOW_MUCH.format(pcs=4.6, size="230 x 75") + " The website says 5 per sq ft (that assumes about 5 mm joints)."),
    "Precision Press Textured": dict(installation=BRICK_TILE_INSTALL_V2,
        faq="HOW MUCH: quote on wall area in sq ft + 5% (priced per sq ft). Size and pieces per sq ft: confirm with the office."),
    "Handmade Single Tone": dict(pieces_per_sqft=4.9, installation=BRICK_TILE_INSTALL_V2 + " Handmade sizes vary slightly: mix tiles from several boxes for an even look.",
        faq=TILE_HOW_MUCH.format(pcs=4.9, size="230 x 70")),
    "Handmade Wild Colors": dict(pieces_per_sqft=4.9, installation=BRICK_TILE_INSTALL_V2 + " Mix tiles from several boxes so colours spread evenly.",
        faq=TILE_HOW_MUCH.format(pcs=4.9, size="230 x 70")),
    "Wirecut KilnEdge": dict(installation=BRICK_TILE_INSTALL_V2,
        faq="HOW MUCH: quote on wall area in sq ft + 5% (priced per sq ft). Size and pieces per sq ft: confirm with the office."),
    "Handmade Linear": dict(pieces_per_sqft=4.7, installation=BRICK_TILE_INSTALL_V2,
        faq=TILE_HOW_MUCH.format(pcs=4.7, size="300 x 55") + " Price: on request; confirm with the office."),
    "Flexible Brick Tile": dict(
        installation="1) Surface clean, smooth, dust-free and sound (plaster, putty, board or old tiles that are firmly fixed). "
            "2) Spread the recommended flexible tile adhesive (C2TE) with a notched trowel. "
            "3) Press each tile in; it bends around round columns, arches and curved walls, and cuts with a knife or scissors. "
            "4) Keep even joints; finish joints as per the product (pointing or left with the adhesive). No anchors, almost no load on the wall.",
        faq="HOW MUCH: quote on surface area in sq ft + 5%. Round column: area = 3.14 x diameter x height (in ft). Priced per sq ft."),
    "Elevation Bricks": dict(pieces_per_sqft=4.6,
        installation="Built like normal brickwork in cement-sand mortar: about 1:6 for 9-inch outer walls, 1:4 for 4.5-inch partitions; "
            "10 mm joints, struck or raked neatly as you go. Keep the brick face clean while building (mortar stains are hard to "
            "remove later). Exterior: breathable silane-siloxane sealer after curing. No plaster or paint needed.",
        faq="HOW MUCH (exposed brick, 230 x 75 face, 10 mm joints): about 4.6 bricks per sq ft of wall face for a 4.5-inch (half-brick) wall, "
            "about 9.2 per sq ft for a 9-inch wall; add 5% for breakage. Price is per brick, so cost per sq ft = price x bricks per sq ft."),
    "Capsule Brick": dict(pieces_per_sqft=6.5,
        faq="HOW MUCH: about 6.5 pieces per sq ft (195 x 60 mm face with 10 mm joints) + 5%. The exact count depends on the pattern: confirm the pattern first. Price is per piece."),
    "Clay Breeze Blocks": dict(pieces_per_sqft=2.0,
        installation="Non-load-bearing screen. 1) Build on a level concrete footing, beam or slab, ideally between RCC columns or a steel frame. "
            "2) Soak clay blocks in water before laying so they do not suck water out of the mortar. "
            "3) Lay in cement mortar with 8-10 mm joints, from the corners/columns towards the middle. "
            "4) Put reinforcement (rod or wire mesh) in the joints every 2nd-3rd course and tie it into the columns. "
            "5) Walls higher than about 6 ft (1.8 m) or free-standing need a frame / engineer. Cap the top course.",
        faq="HOW MUCH: about 2 blocks per sq ft (205 x 205 mm with 10 mm joints) + 5% for breakage. Wall area = width x height in ft. "
            "Price is per block, so cost per sq ft = block price x 2. The website says 2.5 per sq ft, which is too many for this size."),
    "Concrete Breeze Block": dict(pieces_per_sqft=2.1,
        installation="Same as Clay Breeze Blocks: footing/beam, cement mortar 8-10 mm joints, reinforcement every 2nd-3rd course tied to columns, "
            "frame or engineer above about 6 ft. Concrete blocks are not soaked as much as clay; dampen them in hot weather.",
        faq="HOW MUCH: about 2.1 blocks per sq ft (200 x 200 mm with 10 mm joints) + 5%. Rs 50 per block, so about Rs 105 per sq ft."),
    "Facade Panel": dict(
        installation="Dry rainscreen system, no adhesive: aluminium wall brackets anchored to the structure, vertical aluminium T-profiles/rails, "
            "panels hung on aluminium clips with a ventilated air cavity behind (insulation can go in the cavity). The sub-frame is engineered "
            "for wind load and installed by a facade contractor. Ask for elevation drawings and building height before quoting.",
        faq="HOW MUCH: quote on facade area in sq ft (about 0.5 panels per sq ft for 300 x 600 mm) + 5%. Sub-frame and installation are priced separately."),
    "Designer Clay Ceiling": dict(pieces_per_sqft=1.5,
        faq="HOW MUCH: sloping roof area (or ceiling area) x 1.5 tiles per sq ft + 5%. Rs 48 per tile (12 x 8 inch, 300 x 200 mm) plus GST, "
            "so about Rs 72 per sq ft. Roof ceiling: use the sloping area, not the floor area (floor area x 1.15 at 30 deg, x 1.41 at 45 deg)."),
    "Mangalore Pressed": dict(pieces_per_sqft=1.4,
        installation="On a sloping frame of steel or wooden purlins and reepers (battens), tiles interlocking with overlap; directly on reepers, "
            "on flat tiles, or on ceiling tiles laid over the reepers (IS 2858). Interlocking Mangalore tiles need a slope of at least about 22 deg; "
            "steeper (30-45 deg) is common and sheds heavy rain better. Ridge tiles along the top; tie down tiles in high-wind or coastal edges.",
        faq="HOW MUCH: about 15 tiles per sq m = 1.4 per sq ft of SLOPING roof area + 5-10% breakage. Sloping area = floor (plan) area x 1.15 at 30 deg, "
            "x 1.41 at 45 deg. Ridge tiles: about 3 per running metre of ridge. Price is per tile."),
    "Pressed Floor Tile": dict(pieces_per_sqft=1.0,
        installation="1) Level, cured base. 2) Lay on a cement-sand mortar bed (20-40 mm, good for uneven floors) or with tile adhesive on a flat screed. "
            "3) Joints 5-8 mm (handmade sizes vary). 4) Clay is porous: seal the tiles (2-3 coats of penetrating sealer) before grouting so grout "
            "does not stain, and again after. Outdoors: sealed tiles only.",
        faq="HOW MUCH: floor area in sq ft x 1 tile per sq ft (300 x 300 mm) + 10% for cuts at walls and corners. Price per tile is about the price per sq ft."),
    "Hexagonal Clay Floor Tile": dict(
        installation="Same as Pressed Floor Tile: level base, mortar bed or adhesive, 5-8 mm joints, seal before and after grouting. "
            "Hexagons need cut half-pieces along walls: plan the layout from the room centre.",
        faq="HOW MUCH: floor area + 10-12% (hexagon edges waste more). Size and pieces per sq ft: confirm with the office."),
}
for _r in ROWS:
    _r.update(TRAINING.get(_r["series"], {}))

COMPANY_FACTS = """Company facts (from claytile.in; use exactly):
- Free samples for architects and designers, usually delivered in about 48 hours.
- Delivery time by city (use the exact line for the client's city):
  Mumbai: same day or next day
  Pune: 1-2 days
  Nashik: 1-2 days
  Ahmedabad: 2-3 days
  Goa: 2-3 days
  Nagpur: 2-3 days
  Aurangabad: 2-3 days
  Hyderabad: 2-4 days
  Delhi NCR: 3-4 days
  Jaipur: 3-4 days
  Bengaluru: 3-5 days
  Chennai: 3-5 days
  Kolkata: 4-5 days
  Kochi: 4-5 days
  Other cities: say you will confirm the delivery time.
- All clay products are kiln-fired natural clay, A1 non-combustible; colour is fired in and does not fade.
- Phone and WhatsApp: +91 80800 81951 or +91 88811 99978."""

COLS = ["series", "category", "what_it_is", "size_mm", "thickness_mm", "weight_kg_m2", "pieces_per_sqft",
        "water_absorption", "firing_c", "price_low", "price_high", "price_unit", "finishes", "best_for",
        "avoid_for", "installation", "maintenance", "selling_points", "compare_with", "faq", "keywords"]


def lit(v):
    if v is None:
        return "null"
    if isinstance(v, (int, float)):
        return str(v)
    return "'" + str(v).replace("'", "''") + "'"


def sql() -> str:
    values = ",\n".join("(" + ", ".join(lit(r.get(c)) for c in COLS) + ")" for r in ROWS)
    updates = ", ".join(f"{c} = excluded.{c}" for c in COLS[1:])
    return (
        f"insert into public.product_knowledge ({', '.join(COLS)}) values\n{values}\n"
        f"on conflict (series) do update set {updates}, updated_at = now();\n"
        f"insert into public.settings (key, value) values ('company_facts', {lit(COMPANY_FACTS)})\n"
        f"on conflict (key) do update set value = excluded.value;\n"
    )


if __name__ == "__main__":
    import sys
    if "--json" in sys.argv:
        print(json.dumps({"rows": ROWS, "company_facts": COMPANY_FACTS}, ensure_ascii=False, indent=1))
    else:
        print(sql())
