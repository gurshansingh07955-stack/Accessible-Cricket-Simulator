# Career shop: helmet and arm guards (patch 187)

The shop (Career tab > Earnings > Shop) now sells four items, each in Silver, Golden and Diamond, bought and replaced exactly like the gloves and pads:

| Item | Silver | Golden | Diamond | What it does |
|---|---|---|---|---|
| Gloves | 120 | 1,500 | 18,000 | cut the chance of any injury by up to 20% |
| Pads | 180 | 2,200 | 26,000 | cut the chance of any injury by up to 20% |
| Helmet | 250 | 3,000 | 35,000 | stops injuries to the head (a blow to the head, a concussion, a serious concussion) |
| Arm guards | 90 | 1,100 | 13,000 | stops injuries to the arm (shoulder, forearm, elbow) |

## How the helmet and the arm guards work
After a match an injury is rolled as before (the gloves and pads have had their say). If it is a head injury or an arm injury, the helmet or the arm guards get a chance to stop it: `CareerShop.AREA_SAVE` (75%) times their **coverage**. Then "Your helmet took a hard knock and saved you from an injury." (or arm guards) is added to the match report.

Coverage is the same as for gloves and pads: gear made for the level of the match (Silver club, Golden state, Diamond international and franchise league) or higher works fully; one level below half; two levels below a quarter.

They do not change how often you are injured, only which injuries happen: about a quarter of injuries are to the arm and about a sixth to the head (new injuries were added to each list for this; no old injury was removed). A full Diamond set (helmet and arm guards, with Diamond gloves and pads) at international level cuts injuries by about 60% altogether.

## Dials
`CareerShop.AREA_SAVE` (how often they stop an injury), `CareerShop.AREA_GEAR_PROTECTS` (false: the items are sold but do nothing), the prices in `CareerShop.kt`, the injury lists and `HEAD_INJURIES` / `ARM_INJURIES` in `CareerHealth.kt`.

Saved in the career as `helmetTier` and `armGuardTier` (0 = none), so older saves load with none.
