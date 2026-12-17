# Changelog

All notable changes to the **Chessy** project will be documented in this file.

## [1.10.0] - 2026-12-17
### Added
- **Continue your last game**: the game in progress is saved as you play. When you open Chessy again after closing it, you're asked whether to **Continue** from where you left off or start a **New Game**. The side you play, the board's orientation and a gambit Stockfish was set to play are kept too. Finished and resigned games aren't offered.

### Fixed
- **The game no longer goes back to the starting position after switching to Termux** (for example to change the engine). Android sometimes closes Chessy in the background. The game now carries on where it was, without asking.

## [1.9.1] - 2026-12-17
### Fixed
- **Stockfish picks each selected gambit about equally often.** Before, every recorded line counted separately, so a gambit with many lines (say a King's Gambit with dozens) was played almost every game and one with few lines (a Scotch Game) hardly ever. Now Stockfish first picks a gambit, each one equally likely, then a move from it. Each different move inside a gambit is equally likely too, however many lines follow it.

## [1.9.0] - 2026-12-16
### Added
- **Import Folder** in My Gambits imports a whole folder of gambit `.txt` files at once, subfolders included.
  - A list of every gambit found opens first, all ticked. Untick the ones you don't want, or use **Select All / Select None**. Gambits you already have are marked **(updates existing)**.
  - Each file becomes one gambit, named by its `# Name:` line, or else after the file (`scotch_gambit.txt` → Scotch Gambit).
  - The side comes from a `# Side: White/Black` line, or from "white" or "black" in the file or folder name. You're asked once for any that don't say.
  - A file named like a gambit you already have updates it instead of adding a copy, so importing the same folder again brings it up to date.
  - A progress bar shows while files are read and saved. Afterwards a summary lists what was added, updated and skipped, and why.
- **File headers**: gambit files can start with `# Name:`, `# Side:` and `# Shows from:` lines. Exported files get the name and side written in. **Load File** in the editor fills in the name and side from them.
- **Name shows from**: an opening's name is kept hidden until the game reaches a set position (by any move order), so it doesn't give the opening away early. Until then Stockfish's status shows "book move".
  - By default the name shows once the gambit's main line has been played.
  - To pick a different point, play to that move in the Opening Studio and tap **Name Shows From Here**, or write `# Shows from: 1. e4 e5 2. Nf3 Nc6 3. Bc4` (or just `# Shows from: 3. Bc4`) in the file.
  - The Studio shows the opening's name once it's reached, and the editor shows where it starts.
- The screen stays on while a game or the Opening Studio is open.

### Fixed
- Scrolling My Gambits with many gambits no longer lags or shows "Chessy isn't responding". The list used to read each gambit's file while scrolling.

### Removed
- The **+ Create Your First Gambit** button on the empty gambit list. **+ Create Gambit** above it does the same thing.

## [1.8.0] - 2026-12-15
### Added
- **Scan Board** in Custom Position: reads a position from a photo of a laptop screen or a screenshot showing a lichess or chess.com board in its default theme.
  - **Learn Pieces** once per site, from a picture of the starting position. The app learns that site's pieces and empty squares from it, whichever side is at the bottom.
  - **Read Position** then reads any position from that site and loads it into the editor.
- **In-app camera** (CameraX):
  - The board is found automatically, as in a document scanner. A green 8×8 grid snaps onto the board in the live preview, and the board is found again in the picture taken.
  - Exposure is metered on the board and starts darker, so white pieces don't wash out. A **Brightness** slider adjusts it, and tapping the preview focuses there.
- **Pick Image** reads a screenshot or saved photo. A screenshot in a site's default colors is found exactly by its colors.
- **Adjust corners**: if the board wasn't found, or the grid sits off, drag the four corners onto the board's corners.
- **Image enhancement**: the board is straightened, smoothed only when the picture is grainy (screen moiré), and its brightness evened out square by square. This flattens a screen that fades or washes out toward one side. The result screen's **Scan** view shows the cleaned-up board the position was read from.
- **Reading**:
  - Each piece's type comes from its outline, matched against both colors' pieces, so faint washed-out pieces are still recognised.
  - Its color comes from comparing it with the learned pieces on the same square color, which also works for queens and kings on squares the starting position doesn't show them on (as in Chess960).
- **Swap Colors** on the result screen: while it's on, tap a piece to switch it between white and black.
- **Picture shows the board from Black's side** switch, set automatically when Black is at the bottom.
- The app asks for camera permission only when you open the camera. Phones without a camera can still pick images.

## [1.7.1] - 2026-12-14
### Changed
- **960 button in Custom Position**: Instead of a random setup, it now fills both second ranks with pawns and leaves the back ranks empty apart from the kings, for you to fill. **Mirror for the other side** still turns on, so filling White's back rank fills Black's too.
- After 960, castling rights switch on by themselves once a king has a rook on that side of it. Setting the castling boxes yourself stops this.

### Removed
- The random Chess960 position generator.

## [1.7.0] - 2026-12-14
### Added
- **Chess960 in Custom Position**:
  - New **960** button: sets up one of the 960 Chess960 starting positions at random. Pawns fill both second ranks, and Black's back rank mirrors White's (bishops on opposite colors, king between the rooks).
  - New **Mirror for the other side** switch (turned on by 960): each piece you place, remove or move also appears on the matching square for the other color.
- **Chess960 castling**:
  - Castle by tapping your king, then the rook to castle with (or dragging the king onto it). The king and rook end on g1/f1 (kingside) or c1/d1 (queenside), wherever they started, as in standard chess.
  - Full Chess960 rules: the squares both pieces cross must be empty apart from themselves, and the king may not castle out of, through or into check.
  - FEN castling rights can be written as `KQkq` or as rook file letters (e.g. `HAha`). Chessy writes a letter only when needed to tell two rooks apart.
  - Stockfish, the evaluation bar and game review are told the game is Chess960 (`UCI_Chess960`), so castling moves are understood both ways.
  - Tests compare the move generator with Stockfish's move counts on Chess960 positions (skipped where Stockfish isn't installed).

### Changed
- A FEN whose king stands off the e-file between its rooks now keeps its castling rights and castles by Chess960 rules, instead of losing them.

## [1.6.1] - 2026-12-12
### Fixed
- **Move classification**:
  - A move that still gains from the opponent's mistake, but lets most of the chance go (e.g. winning a knight when their queen was hanging), is now a **Miss** instead of a **Blunder**. Ending up worse off than before the opponent's mistake is still judged as usual.
  - White's checkmating move could be labelled a Blunder when Stockfish preferred a different mate. A checkmating move is now always at least **Best**.
- **Evaluation bar**: When White delivers checkmate, the bar now fills to White's side instead of Black's.

### Added
- A test that runs move classification against a real Stockfish on known games (Scholar's, Fool's and Legal's mate). It runs where Stockfish is installed and is skipped otherwise.

## [1.6.0] - 2026-12-11
### Added
- **Let the Reviewer Engine Play** (for the rare moment Stockfish needs help):
  - Tap Stockfish's player card above the board, then **Reviewer Plays**, and the reviewer engine on the eval port plays Stockfish's move instead.
  - Right after Stockfish moved, its move is taken back and replaced. While Stockfish is thinking, or when it's Stockfish's turn, its search is stopped and the reviewer plays.
  - The reviewer thinks to depth 20 or for 6 seconds, whichever comes first. If it picks the same move as Stockfish, you're told so.
  - If the reviewer engine can't be reached, Stockfish's move is kept, or Stockfish plays as usual.

## [1.5.2] - 2026-12-09
### Fixed
- **Game Settings and Termux setup sheets**: Both now scroll and open at full height, instead of being cut off at the bottom on smaller screens (the new evaluation settings made them taller than the screen).

## [1.5.1] - 2026-12-09
### Added
- **Any UCI engine for the evaluation bar and move labels**:
  - New **Eval Engine** field in Settings: enter the engine's command or path in Termux (e.g. `stockfish`, `lc0`, `~/engines/berserk`). Settings shows the matching bridge command, ready to copy, and the Termux setup sheet uses it too.
  - A leading `~` becomes `$HOME` in the bridge command, and commands with arguments are quoted (e.g. `EXEC:"lc0 --weights=…"`).

### Fixed
- **Eval bridge with engines other than Stockfish**:
  - Chessy now waits for the engine's `uciok` and `readyok` replies before starting a search, so engines that ignore early commands or take time to load (like Lc0) work.
  - MultiPV is only set when the engine offers it. Engines without it still get Brilliant labels; only the "only good move" kind of Great needs it.
  - Every analysis is capped by time as well as depth, so engines that count depth differently can't search forever.

## [1.5.0] - 2026-12-09
### Added
- **Evaluation Bar**:
  - A vertical bar beside the board shows who is better, with the advantage in pawns (e.g. `1.3`) or mate (`M3`). It updates live as Stockfish searches deeper and flips with the board.
  - It runs on a **second Stockfish** behind its own socat bridge (default port `2223`), so analysis never slows down the engine you play against: `socat TCP-LISTEN:2223,reuseaddr,fork EXEC:stockfish`. The command is in the Termux setup sheet.
  - The bar turns grey when the eval bridge isn't running; the game works without it.
- **Move Classification** (following chess.com's published rules):
  - Every move, yours and Stockfish's, is labelled **Brilliant**, **Great**, **Best**, **Excellent**, **Good**, **Book**, **Inaccuracy**, **Mistake**, **Miss** or **Blunder**.
  - Labels appear as a badge on the board, as a line such as "Nf3 is a blunder ??" on your player card, and as coloured, annotated moves (`Nf3??`, `Bxf7+!!`) in the move list.
  - Moves are judged by how much they lower the mover's winning chances compared with Stockfish's best move, using chess.com's expected-points limits. Brilliant, Great and Miss follow chess.com's definitions.
  - Uses the same eval port as the evaluation bar. Positions are analysed once and remembered, so undo and "different move" stay fast.
- **Settings**: New **Show Evaluation Bar** and **Classify Moves** switches and an **Eval TCP Port** field.

## [1.4.0] - 2026-12-09
### Added
- **Opening Studio** (the GambitStudio app, now part of Chessy):
  - Record opening lines by playing moves for both sides on the board, and branch into new variations with single-move Undo.
  - Train an opening: the recorded moves for the opening's side are auto-played, with chips for alternative recorded moves and an Auto-Play toggle.
  - Transpositions are recognised: reaching a recorded position by a different move order continues from the recorded moves, and saving reuses its recorded continuations.
  - Lines are saved straight into Chessy's opening book, so no export/import between apps is needed.
  - Open it from **My Gambits** with **Opening Studio: Record & Train**, or with the new **Train** button on each opening.

### Changed
- **My Gambits list**: Each opening's action buttons (Edit, Train, Face This) now sit on their own row below the moves, so long opening names are no longer squeezed.

## [1.3.1] - 2026-11-27
### Fixed
- **Opening files with several starting lines**:
  - Opening files can now hold more than one line starting from move 1 (e.g. `1. e4 e5 2. Nf3 Nc6` and `1. Nf3 Nc6 2. e4 e5`). Previously every extra line starting with `1.` was read as a continuation of the first line, rejected as illegal, and ignored.
  - Opening files exported by GambitStudio that include alternative move orders (transpositions) now load in full, and Stockfish plays every recorded move order from the opening book.
- **Opening name detection**:
  - The current opening is now detected from every line recorded in its file, not just the first line. The opening name appears as soon as a recorded alternative move order is played, instead of only after the first book move.

## [1.3.0] - 2026-11-26
### Added
- **Custom Positions**:
  - Start a game from any position via the new **Custom Position** option in the New Game sheet.
  - Visual board editor: pick a piece from the palette and tap squares to place it; tap it again (or use the eraser) to remove it.
  - The editor starts with only the two kings. Kings cannot be added or removed, but can be moved by tapping the king and then the target square.
  - Side-to-move toggle and castling checkboxes (castling options are only enabled when the king and rook are on their original squares).
  - FEN field kept in sync with the board, with paste and copy support, plus **Clear**, **Initial**, **Current** and **Flip** shortcuts.
  - Live validation blocks impossible positions (missing kings, pawns on the back rank, side not to move in check, or positions that are already checkmate, stalemate or a draw).
  - Move numbering continues from the FEN, and exported PGNs include the `SetUp`/`FEN` tags. The opening book is disabled for custom positions.

### Changed
- **New chess pieces**: Replaced the piece set with a new vector piece set that stays sharp at any board size.
- **New app icon**: Orange knight icon, with adaptive icon support for all launcher shapes.
- **Make a move on behalf of Stockfish**: No longer shows toast messages when entering, playing or cancelling a move for Stockfish.
- **README**: Restyled, with the release badge now updated automatically by the release workflow.

### Fixed
- **Game Over popup**: The result popup no longer reappears when starting a new game (or on screen rotation) after a game has ended.

## [1.2.0] - 2026-10-24
### Added
- 'Make a move on behalf of Stockfish' feature added

## [1.1.1] - 2026-10-17
### Fixed
- Bug Fixed

## [1.1.0] - 2026-10-17
### Fixed
- **Alternate moves**:
  - Another button has been introduced for alternative moves
  - Manual repititive play prevention

## [1.0.2] - 2026-10-14
### Fixed
- **Pawn promtion board**:
  - Every piece now is shown.

## [1.0.1] - 2026-10-13

- **Pawn Promotion Dialog Fix**:
  - Redesigned the promotion dialog with responsive proportional weights, explicit window constraints, and piece labels, ensuring all four promotion pieces (Queen, Rook, Bishop, Knight) are fully visible and clickable without clipping across all phone screen sizes and display densities.
  - Added a Cancel button and outside-touch cancellation so promotion can be cancelled cleanly if triggered accidentally.
- **Game Over Dialog Polish**:
  - Removed the placeholder "Review Board" button from the Game Over dialog.
  - Redesigned action layout with a primary "New Game" button and a clean, full-width outlined "Copy PGN" button with instant visual feedback.
- **King-in-Check Highlight**:
  - Replaced subtle red check highlight with vivid violet (`#8E24AA`, alpha 230) for clear visual contrast on both light and dark squares.
- **Engine & Gambit Status Color Indicators**:
  - Dynamic board status coloring: Blue status background while playing predefined gambit moves from the opening list; automatically switches to Green when Stockfish takes over and begins calculating moves.
- **Performance & ANR Fixes**:
  - Moved socket engine communication and intensive move generation off the main thread to completely eliminate "App isn't responding" (ANR) warnings.
- **UI Streamlining**:
  - Silenced startup toast notifications ("Stockfish started as...") for a clean, distraction-free match start.
- **APK Size Optimization**:
  - Enabled R8 resource shrinking, ProGuard optimizations, and trimmed unused resources, reducing release APK size to ~1.6 MB.
- **Automated CI/CD Pipeline**:
  - Added GitHub Actions release workflow (`.github/workflows/release.yml`) with automated unit tests, signed APK build, artifact upload, and GitHub Releases publication.
  - Added build summary table generator and automated changelog release notes extractor.
- **Version Bump**:
  - Bumped `versionCode` to `2` and `versionName` to `1.0.1` for seamless in-place app updates.

## [1.0.0] - 2026-10-10

### Added
- **Manual Engine Location & Phone Storage Access**:
  - Implemented manual engine path specification in Termux with quick presets (`stockfish`, `usr/bin/stockfish`, `~/stockfish`, `~/storage/shared/stockfish`).
  - Added support for `termux-setup-storage` allowing Stockfish to reside in phone shared storage (`~/storage/shared/`).
  - Integrated system file picker to select engine files directly from phone storage.
  - Added live engine diagnostics console reporting exit codes, stdout, and stderr.
  - Added manual confirmation / override option ("I've Installed It") to avoid blocking users on false-negative auto-detection.
- **Strict Termux Stockfish Policy**:
  - Exclusively powered by Stockfish in Termux (`com.termux.RUN_COMMAND` intent and localhost socket).
  - No online engines, no built-in engines. Prerequisite gate guides setup when Termux is not installed.
- **Core Chess Rules & Engine**:
  - Full chess rule implementation in Kotlin (castling, en passant, pawn promotion, 50-move rule, check/checkmate/stalemate detection).
  - Algebraic notation (SAN) generation and PGN export.
  - FEN parser and serializer.
- **Lichess Visual Theme**:
  - Default Lichess brown board styling (`#F0D9B5` / `#B58863`).
  - Authentic Lichess **cburnett** vector pieces for all 12 piece types.
  - Check highlights, legal move dots and capture rings, and last move indicator.
- **UI & Experience**:
  - Signature Vibrant Orange (`#E64A19`) theme inspired by Bazarnote.
  - Sleek dark surface cards (`#2C2C2C` / `#363636`).
  - Single player vs Engine experience (play as White or Black).
  - Horizontal move history list with real-time scrolling.
  - Undo move, Flip board, Resign, and PGN export.
