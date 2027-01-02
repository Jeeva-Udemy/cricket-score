# Cricket Scorer (Jetpack Compose + MVVM + Room)

## Building the APK with no local Android Studio (GitHub Actions)
This repo includes `.github/workflows/build-apk.yml`, which builds a release
APK on GitHub's servers every time you push to `main` or `test` — you never need
Android Studio or the SDK installed locally.

1. Push this project to your GitHub repo (see commands below).
2. Go to your repo → **Actions** tab. The "Build APK" workflow starts
   automatically (or click **Run workflow** to trigger it manually).
3. When it finishes (green check), click into the run → scroll to
   **Artifacts** → download `cricket-scorer-apk`. That's a zip
   containing `app-release.apk` — copy it to your phone and install it
   (enable "install from unknown sources" if prompted).

### Pushing this code to your repo
From inside the extracted `CricketScorer/` folder:
```bash
cd CricketScorer
git init
git branch -M main
git remote add origin https://github.com/Jeeva-Udemy/cricket-score.git
git add .
git commit -m "Initial commit: Cricket Scorer Android app"
git push -u origin main
```
Notes:
- If `git remote add origin` fails with "remote already exists" (e.g. you
  already ran `git init` before), use
  `git remote set-url origin https://github.com/Jeeva-Udemy/cricket-score.git`
  instead.
- GitHub no longer accepts your account password over HTTPS. When `git push`
  prompts for a password, use a **Personal Access Token** instead (GitHub →
  Settings → Developer settings → Personal access tokens → generate one with
  `repo` scope, and paste it in place of the password), or push over SSH if
  you have an SSH key set up.
- Every subsequent push to `main` will re-trigger the build automatically.
- **Try changes first:** push to `test`. That builds the APK but sends it to nobody, unless the
  Admin chose `test` on the web page. Merge into
  `main` when it works; that updates the web page download and all testers.

## One-time setup: Google Sign-In for Backup & Resync
The "Backup & Resync" feature signs the user into Google and reads/writes a single
file in their Drive "App Data" folder. Google matches sign-in attempts against an
**OAuth 2.0 Client ID** registered in Google Cloud Console for this exact
`applicationId` + signing-certificate fingerprint — if that registration doesn't
exist (or doesn't match), sign-in fails with `DEVELOPER_ERROR`, which is what you
were seeing.

This repo now signs every build, debug and release (locally and in GitHub Actions) with a fixed,
committed keystore at `app/debug.keystore`, so the fingerprint below is permanent —
it will never change between builds or machines. You only need to register it once:

1. Go to the [Google Cloud Console](https://console.cloud.google.com/), create a
   project (or pick an existing one).
2. **APIs & Services → Library** → search "Google Drive API" → **Enable**.
3. **APIs & Services → OAuth consent screen** → configure it (External is fine for
   testing; add your own Google account under "Test users" if the app stays in
   "Testing" mode).
4. **APIs & Services → Credentials → Create Credentials → OAuth client ID**:
   - Application type: **Android**
   - Package name: `com.example.cricketscorer`
   - SHA-1 certificate fingerprint: `7F:12:D4:09:6A:EC:67:B6:9D:3D:24:9F:A2:90:3C:ED:D6:06:39:59`
5. Save. No download or code change is needed afterwards — Android matches sign-in
   attempts to this client ID purely by package name + SHA-1 at runtime.

Reinstall the APK on your device after registering (an existing install can cache
the old failed sign-in state), then try Backup & Resync again.

⚠️ If you ever regenerate `app/debug.keystore` (e.g. `keytool -genkeypair ...`
again), the SHA-1 above changes and you must update the OAuth client to match.
Otherwise, leave the committed keystore file alone.

## How to open (optional — only if you later get Android Studio)
1. Open the `CricketScorer/` folder in Android Studio (Koala or newer).
2. Let Gradle sync (uses KSP for Room's annotation processing — no `kapt` needed).
3. Run on a device/emulator with API 24+.

## Project layout
```
app/src/main/java/com/example/cricketscorer/
├── model/Enums.kt                 TossDecision, ExtraType, WicketType
├── data/
│   ├── MatchEntity.kt             Room entity — 1 row per match
│   ├── InningsEntity.kt           Room entity — 1 row per innings (running score)
│   ├── BallEventEntity.kt         Room entity — 1 row per ball (audit log / undo)
│   ├── Converters.kt              Room TypeConverters for enums
│   ├── CricketDao.kt              All queries (Flow-based reads, suspend writes)
│   ├── CricketDatabase.kt         RoomDatabase singleton
│   └── CricketRepository.kt       Single source of truth used by ViewModels
├── viewmodel/
│   ├── MatchSetupViewModel.kt     Form state + validation, creates Match + Innings #1
│   ├── ScoringViewModel.kt        The scoring engine (see below)
│   └── ViewModelFactory.kt        Manual DI (no Hilt, to keep the sample self-contained)
├── ui/
│   ├── MatchSetupScreen.kt        Team names, overs, toss winner + decision
│   └── ScoringScreen.kt           Live scoreboard + run/extra/wicket controls
├── CricketApplication.kt          Provides the Database/Repository singletons
└── MainActivity.kt                NavHost: "setup" -> "scoring/{matchId}/{inningsId}"
```

## Scoring engine rules (`ScoringViewModel.applyDelivery`)
- **Legal vs illegal delivery**: WIDE and NO_BALL do **not** consume one of the 6
  balls in the over. BYE and LEG_BYE **do** consume a ball (they're legal
  deliveries, the batsman just didn't hit it).
- **Over completion**: once 6 legal balls have been bowled, `completedOvers`
  increments, `ballsThisOver` resets to 0, and the strike automatically rotates
  (the batsmen change ends between overs).
- **Strike rotation mid-over**: rotates whenever the *run count taken by the
  batsmen* is odd (1 or 3). This applies to normal runs and to any runs run on
  a wide/no-ball/bye/leg-bye.
- **Wickets**: increments the wicket count and brings in "the next batsman"
  (tracked as an incrementing number, since no player roster is captured — see
  "Simplifications" below) at the striker's end. For a run-out you can record
  how many runs were completed before the dismissal.
- **Innings switch**: triggered automatically when overs are used up, the side
  is all out (10 wickets), or (in the 2nd innings) the target is reached.
  On switch, the batting/bowling teams swap and `target = firstInningsRuns + 1`.
- **Match completion**: computed after the 2nd innings ends — win by wickets,
  win by runs, or a tie — and persisted on the `MatchEntity`.
- **Undo**: deletes the last `BallEventEntity` and reverses its exact effect on
  the innings totals/over count, including correctly stepping back over an
  over boundary.

## Simplifications (called out explicitly, since a full production scorer is a
much larger project)
- No player roster/name input — batsmen are tracked as "Batsman 1, 2, 3…" and
  there's no individual batsman/bowler stats (runs faced, economy, etc.). This
  was out of scope per the requirements (only team names were requested), but
  the `strikerBatsmanNumber` field on `BallEventEntity` gives you a hook to
  build per-batsman stats later.
- No bowler tracking/rotation — the requirements didn't call for a bowling
  team roster either.
- Wicket + wide/no-ball combinations (e.g., run-out off a wide) aren't modeled
  as a single compound event — the UI treats "extra" and "wicket" as separate
  actions, matching how most simple scoring apps work.
- Follow-on, DLS/rain rules, and super overs are not implemented.

## Recent changes
- **New match, Who is playing?** - players are listed by team, and each team opens and closes like the days in Matches.
  The team itself is open at first; a closed team shows how many of it are chosen.
- **Correct a player's name during the match** - More > Correct a player's name, or the menu at the top, on the phone
  that is scoring. Changes the whole match from the first ball, also who is playing (`stats/MatchRename.kt`). If the
  right name is in the match already, the two are joined, unless they can't have been one person. "Change batters"
  (was "Edit batters") is for a different player from the next ball on.
- **Player names always look like "Raja Teacher"** - typed as RAJA TEACHER or raja teacher, they are saved with a
  capital at the start of each word, so a scorecard can't show one player twice (`stats/NameCase.kt`, `proper`
  in index.html; change both together). Names already saved on a phone are changed when the app opens; names from
  older app versions are changed as they are read. Different spellings still need "Combine players".
- **Each live match shows once, and goes away when it ends** - phones that only held a copy of a match had their
  own live entry, which nobody ever finished. App and web page now show one entry per match, the copy that is
  furthest on, and none once any phone has finished it (`stats/LivePicker.kt`, `pickLive` in index.html; change
  both together). A copy no longer writes a live entry (`MatchEntity.isFromAnotherPhone`) and isn't offered as
  "Continue scoring" on Home; "Score from this phone" still takes a match over.
- **Choose which branch the web page offers** (Admin: log in on the web page, then "Get the app"). Every branch
  build is a GitHub release, `build-<branch>` for all but main; the choice is `team_squads/app_channel`. Upload
  `index.html` and `manifest.json` to the web page's repo. Android never installs a lower version over a
  higher one: after offering `test`, going back to `main` needs a new build of `main`.
- **Installed version checked before downloading** - the app compares itself with the build on offer
  (`sync/AppUpdate.kt`; card on Home, My account). In Chrome on Android the web page also reads the installed
  version (`getInstalledRelatedApps`; `asset_statements` in the manifest names the web page's address).
- **Update names: Select all / Deselect all**; nothing is ticked at first.
- **Tabs open at once** - `sync/AppData.kt` works out everything the pages show as soon as the app opens
  (first from the phone, then what is new online) and keeps it up to date. Pages read from it instead of
  loading when tapped; the turning circle only shows after pulling down.
- **Tab button changes together with the page** while swiping (`SwipeTabs`).
- **Top 10: most sixes, fours and catches**, in the app and on the web page.
- **Admin can delete any player and any match** - "Delete player" on every player's page, with or without a
  profile (`TeamSyncManager.deletePlayer`; the shared list is `team_squads/removed_players`). Scorecards are not
  changed, so a player who is in one stays listed. "Delete match" is also on Home, in the match itself, in
  Live matches and in All phones (`sync/MatchDeletion.kt`).
- **Update names in all matches** (Admin; menu of Stats and of Player profiles) - combining players only adds
  their stats up. This also writes the chosen name into every saved match, team and profile, on all
  phones and in Firestore. The corrections are the shared list `team_squads/name_fixes`
  (`stats/NameFixer.kt`, `sync/NameFixHub.kt`); phones with this version apply it on their next sync. Matches
  being played are left alone. It also lists the same name in two teams, to combine with one tap.
- **Choose the players before the match** - new step in "New match", also from Teams > Choose players and
  start: everyone on the Players page can be ticked, or a new player added. Scoring then only offers them.
- **Playing for another team** - a guest chosen for a team is linked to the player of their own team
  (`stats/TeamPicker.kt`, saved as an ordinary merge), so the stats stay with one player.
- **Renaming a profile** renames the player: matches and teams under the old name follow, no second entry.
- **Gold, silver and bronze cards** for the first three batters and bowlers in Stats (`ui/MedalCard.kt`)
  and on the web page's Players tab (`medalCard` in index.html, with the rest in the table from the 4th).
- **Email kept with the member** — `team_members/{mobile}.email`, so Existing User brings it back. Phones
  that are already logged in send theirs the next time the app opens; if it is still missing, Existing User asks once.
- **Matches > All phones** opens and closes by day like This phone; the newest day starts open.
- **Ring around every profile picture and initials** (`Modifier.profileRing`).
- **Web page** shows when the newest app was built (from the GitHub release) instead of the last refresh.
- **Existing User** on the login page — logs in with only the mobile number when it is in
  `team_members`, e.g. after reinstalling; otherwise the person logs in as a new user with name,
  mobile number and email. There is no OTP: a number is trusted as typed.
- **Undo gives the ball back to its bowler**, also when the next over's bowler was already chosen.
- **My account > Add my photo** links this phone's login number to a player; the icon on Home follows it.
- **Delete test match** — on Home, in the match's menu and in Matches > This phone (one or all). A
  finished test match shows in the web page's History with a TEST label, for a logged-in Admin only.
- **Test matches (Admin)** — "Test match" when starting a match, or when creating a shared match.
  It stays out of stats, other phones' match lists, backups, the archive and the web page's history.
  Its code starts with TEST and it is mirrored only to the `test_...` collections (`data/TestMode.kt`).
  On the web page, only a logged-in Admin sees it, under Live.
- **Match photos** — match > Photos, in the app and on the web page. Pictures are saved in the Google
  Drive of whoever adds them (folder "Wickt match photos", `backup/DrivePhotos.kt`) and shared as
  "anyone with the link"; Firestore `match_photos` only holds the Drive file ids. Needs the
  `drive.file` scope on the OAuth consent screen, and every uploader as a test user while that
  screen is in "Testing".
- **Profile picture** — shown in the icon on Home and in My account; tap a picture to see all of it.
- **Celebrations** — 50, 100, hat-tricks (wickets, 4s, 6s), 5 wickets, and a short one for every 4, 6
  and wicket, on every phone and web page following the match. Rules: `stats/Milestones.kt` and
  `moment()` in index.html; keep them the same. 50s and 100s are in Stats, profiles and the web page.
- **Redeploy `firestore.rules`** — new: `match_photos`, `test_liveMatches`, `test_rooms`,
  `test_live_scores`, `test_match_photos`.
- **New look ("Nordic Ice / Mint")** — all colours, light and dark, are in `ui/theme/WicktTheme.kt`
  and shared parts in `ui/WicktComponents.kt`. My account → Appearance: Same as phone / Light / Dark.
- **Four tabs at the bottom: Home, Matches, Stats, Teams.** Everything else moved: Share Data,
  Player profiles and Backup are in My account (top right on Home); the team dashboard is in Stats.
- **Match setup in 4 steps**, a new scoring page with Undo and Swap strike. Every wicket
  asks who comes in next; on the wicket that ends the innings it can be left empty. An empty penalty box no longer adds 5 runs.
- **Faster** — release build instead of debug, short page changes, statistics and cloud data worked
  out away from the screen, live matches only followed while Home or Live Match is open.
- **"Who's playing?"** — asked when a match starts, and behind the people icon of every match (web
  page: match > Players, Admin). Matches count for everyone in the selected team, also those who
  only field. Starts with who played earlier that day; a match without a selected team uses that
  (`stats/MatchPlayers.kt`, `sync/MatchPlayersHub.kt`). Innings = went in to bat / bowled.
- **Merges reach the web page and other phones straight away** — one shared list,
  `team_squads/player_merges` (`stats/MergeBook.kt`, `sync/PlayerMergeHub.kt`), updated the moment
  an Admin / Manager merges or reverts. A reverted merge no longer comes back from another phone.
- **Same numbers in the app and on the web page** — both use the same rules for which copy of a
  match counts and for every player / team number. Super Overs are left out of career numbers.
- **"All phones" without updating every phone** — an Admin's phone collects the matches that older
  app versions already have in Firestore (`liveMatches`, `team_matches`) into the archive
  (`MatchArchive.collect`), so only the Admin needs the new version.
- **Player Stats, Rankings, Dashboard and Player Profiles count every match from every phone**, not
  only the matches on this phone (`sync/AllMatches.kt`). Each match counts once. Matches of other
  phones are downloaded once and kept as files, so the numbers also show without internet. Matches
  an Admin deleted are left out on every phone. A player's profile also lists their matches.
- **Profile icon (Home, top right)** — login details, edit them, Log out. Logging out keeps the
  matches and teams on the phone.
- **Pull down to refresh** on the main screens, and **swipe left / right** between Live Score /
  Scorecard / Overs, Batters / Bowlers and the Match History tabs. Overs show newest first.
- **Web page**: a match opens on its own page (own address, Back button) with Scorecard and Overs
  for each innings, and **Get the app** downloads the newest APK. The APK comes from the GitHub
  release that `.github/workflows/build-apk.yml` publishes on every push to `main`, so the
  link never changes. The repository must stay public for the download to work.
- **Wickets name the fielder** — the Wicket dialog asks who took the catch, did the stumping or
  made the run-out (2nd fielder optional). Scorecards show `c Sam b Kumar`, `c & b Kumar`,
  `st Ravi b Kumar`, `run out (Sam/Ravi)`. Catches, stumpings and run-outs count in Player Stats.
- **Player Profiles** — Home tile, or tap a player in Player Stats / Rankings: photo, personal
  details and career numbers. Admin adds/edits/deletes any profile, Manager adds/edits any
  profile, a User adds/edits only their own. Career numbers come from the matches on the phone.
- **All phones (Admin)** — Match History has an "All phones" tab with every match from every
  phone, who entered it, full scorecards, "Save to this phone" and Delete.
- **Mandatory login** — a new number needs name, mobile number and email. New numbers join as User;
  existing Managers and Admins keep their role. A removed member stays removed until re-added.
- **Score from this phone** — if the scoring phone dies, open the match on any other phone (Live
  Match, or Match History) and tap *Score from this phone*. See SYNC_SETUP.md.
- **Room is now called Shared Match** on the Home button and in the app's texts.
- **Row ids are unique across phones** (`data/UniqueId.kt`) — joining a shared match can no longer
  overwrite one of this phone's own older matches that had the same number. (DB v10.)
- **Redeploy `firestore.rules`** — new collections `player_profiles`, `player_photos`,
  `match_index`, `match_archive`.
- **Dashboard** — new Home tile next to Share Data. All-time numbers across every match, drawn
  as bar graphs: wins/losses per team, head-to-head, most runs and most wickets by team, 4s and 6s
  per team, per-team records (most 4s, most 6s, highest innings score, highest overall score), and
  Top-10 lists (overall points, run scorers, wicket takers). Super Overs only decide a tied
  match's winner; they are not counted in runs, wickets or boundaries. Respects Merge players.
- **Match History by date** — the page now lists only the dates played (newest first, with the
  match count); tap a date to expand/collapse that day's matches. The calendar filter still works
  and opens the chosen day automatically.
- **Live Match tab** — Home "Tournaments" is now **Live Match**. It lists every match being
  scored right now on any phone with the app (teams, score, overs, target, batters, bowler,
  this-over balls), updating in real time. Matches appear while scored inside a Room (that is
  what syncs to the cloud); they disappear when completed or after 12 h without updates.
  Data lives in Firestore `live_scores/{roomCode}` (summary only) — **redeploy `firestore.rules`**.
- **Run-out fix** — the Wicket dialog now asks *which batsman* is run out (by name, nothing
  pre-selected), the runs completed, and which end the new batsman comes in at, with a
  "Next ball: X on strike" preview. The scorecard now marks the batsman who was actually
  dismissed (it used to mark the striker when the non-striker was run out), and run-outs are
  no longer credited to the bowler.
- **Rankings / Player Stats** — players are identified by name + team, so two players with
  the same name in different teams stay separate. Names differing only in case/spaces are
  treated as the same player.
- **Merge players** — Player Stats / Rankings → merge icon (or long-press a player), tick the
  duplicate entries (suggested duplicates are shown), choose the correct name → Merge. Stats
  are combined without rewriting scorecards; undo from the history icon. (DB v8: `player_merges`.)
- **Match Dashboard** — dashboard icon on the scoring screen, or "Match summary / share" in
  Match History: the whole match as one image, shareable straight to WhatsApp.
- **Share Data** — Home → Share Data sends squads and/or matches as a file (e.g. on WhatsApp).
  The teammate taps the file and opens it with Wickt, or uses Import from File; data is added
  to theirs (no deletion, duplicates skipped). Match History selection mode can also share just
  the selected matches.

## Team Sharing (Share Data page)
Home → **Share Data**.
- **Login** (first launch) needs name, mobile number and Gmail; edit them later under Share Data →
  Edit profile. The number joins the team as User unless it already has a role.
- **Admin login**: username `root`, password `root` (stored as SHA-256 in
  `data/UserProfileStore.kt` — change both hashes before sharing the app widely).
- **Roles by mobile number**
  - Admin — all options: add/remove members, change roles, upload data.
  - Manager — add members (as Manager or User) and upload data.
  - User — read only; receives the team's data.
- **Adding people**: *Add* → *Pick from Contacts* (no contacts permission needed) or type the
  number. When that person installs the app and enters the same number, the team's matches
  and squads download automatically (on app open, or *Sync now*).
- Admin/Manager phones upload their matches (only the ones that changed) and squads. Imports
  merge into local data; nothing is deleted on anyone's phone.
- Firestore collections: `team_members`, `team_matches`, `team_squads` — deploy the updated
  `firestore.rules`.

**Team Sharing security:** there is no SMS/OTP verification, so a phone is trusted to be the
number typed into it, and the root/root login ships inside the app. Fine for a friendly local
team; for anything more, switch to Firebase Phone Auth + rules that check roles.

## Automatic app updates (Firebase App Distribution)
The email entered in the app is saved to Firestore `tester_requests`. On every push to `main`,
the GitHub workflow builds the APK, adds all new emails as testers (group `team`), uploads
the build to App Distribution (Firebase emails every tester a one-tap install link / notifies
the Firebase App Tester app), and writes `app_release/latest` so the app shows a
"New version available → Update" card on Home.

One-time setup (in the Firebase project owned by your account):
1. Firebase console → **App Distribution** → Get started (for the Android app).
2. Project settings → **General**: copy the Android **App ID** (`1:…:android:…`).
3. Project settings → **Service accounts** → Generate new private key (JSON). In Google Cloud
   IAM give that service account the roles **Firebase App Distribution Admin** and
   **Cloud Datastore User**.
4. GitHub repo → Settings → Secrets and variables → Actions → add
   `FIREBASE_APP_ID` (step 2) and `FIREBASE_SERVICE_ACCOUNT` (the whole JSON from step 3).
5. Deploy `firestore.rules`.

Each tester accepts the first invitation email once (signing in with that Google account);
after that every new build reaches them automatically. Android never allows silent installs,
so the final "Install" tap is always the tester's.

## Backup & Resync = entire app
Choosing **Everything** (the default) backs up and restores the whole app: matches, innings,
balls, squads, players, player merges (Rankings / Player Stats), plus the Rooms list and the
current room, which team this phone scores for in shared matches, remembered player names,
profile (name / mobile / email) and the phone's sync id (see `backup/AppSettingsBackup.kt`).
Not included on purpose: the root-admin login. Automatic backups now also run when squads or
player merges change, and never upload from an empty phone over an existing backup.
