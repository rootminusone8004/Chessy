# Chessy Usage Guide ♟️

## Overview
**Chessy** is a native Kotlin Android chess app strictly designed for **Single Player vs Engine** matches. It is powered exclusively by the **Stockfish** chess engine installed in **Termux**.

---

## Setting Up Stockfish in Termux

To play in Chessy, you must have Stockfish installed in Termux:

### Option A: Standard Termux Installation
1. Install Termux from [F-Droid](https://f-droid.org/packages/com.termux/).
2. Run in Termux:
   ```bash
   pkg update -y && pkg install -y stockfish
   ```
3. Enable external app execution:
   ```bash
   mkdir -p ~/.termux
   echo 'allow-external-apps = true' >> ~/.termux/termux.properties
   ```

---

### Option B: Manual Engine Location & Phone Storage Access (`termux-setup-storage`)

If Chessy does not auto-detect Stockfish or you have a custom Stockfish location/binary:

1. In Termux, run `termux-setup-storage` to allow Termux to interact with your phone's storage:
   ```bash
   termux-setup-storage
   ```
2. You can copy Stockfish to phone storage so it is easily located:
   ```bash
   cp $(which stockfish) ~/storage/shared/
   ```
   *(This places the binary directly in your phone's main shared storage `/sdcard/stockfish`)*
3. In Chessy:
   - Tap **"Locate Engine"** on the prerequisite screen (or the search icon in the top toolbar).
   - Either enter your custom path in Termux (e.g., `~/storage/shared/stockfish`, `/data/data/com.termux/files/usr/bin/stockfish`, or `stockfish`).
   - Or tap **"Pick Engine File from Phone Storage"** to select the engine file from your phone.
   - Tap **"Test Engine"** to see live diagnostic output from Termux!
   - Tap **"Save & Play"** to start your match!

4. **Manual Override ("I've Installed It")**:
   If you have already installed Stockfish in Termux and verified it works in your terminal, tap **"I've Installed It"** on the prerequisite screen to start playing immediately.

---

## Playing Against the Engine

1. **Player Color**:
   - Play as White (you move first) or Black (Stockfish moves first).
2. **Move Execution**:
   - Tap a piece to highlight legal destinations, then tap or drag to the target square.
3. **Pawn Promotion**:
   - Reach rank 8 to choose Queen, Rook, Bishop, or Knight with Lichess pieces.
4. **Controls**:
   - **Undo**: Reverts move history.
   - **Flip Board**: Flips orientation between White and Black.
   - **Resign**: Forfeits the game.
   - **Share / Copy**: Copies PGN or FEN to clipboard.

The screen stays on while a game is open, so the phone won't dim or lock mid-game. It sleeps normally once you leave Chessy.

Your game is saved as you play. If you switch to Termux (say to change the engine) and Android closes Chessy meanwhile, the game is still there when you come back. If you close Chessy yourself, it asks next time whether to **Continue** the unfinished game or start a **New Game**.

### Custom positions and Chess960

Open **Custom Position** to build a position on the board editor or paste a FEN.

- **960** fills both second ranks with pawns and leaves the back ranks empty apart from the kings. It also turns on **Mirror for the other side**, so as you fill White's back rank, Black's fills to match. Tap a king, then a square, to move it; the other king follows.
- With **Mirror for the other side** on, every piece you place, remove or move also appears on the matching square for the other color.
- After **960**, castling rights switch on by themselves as soon as a king has a rook on that side of it. Tick or untick the castling boxes to set them yourself instead.
- To castle in a Chess960 game, tap your king, then the rook you want to castle with (or drag the king onto it). The king ends on g1 and the rook on f1 (kingside), or the king on c1 and the rook on d1 (queenside), wherever they started. Every square the king and rook cross must be empty apart from themselves, and the king may not be in check, pass through an attacked square or land on one.

### Scanning a board from a screen

In **Custom Position**, tap **Scan Board** to read a position shown on lichess or chess.com in their default board and piece themes. Choose the site at the top.

1. **Learn the pieces (once per site).** Show the starting position on the screen. Tap **Take Photo**, or **Pick Image** for a screenshot, then **Learn Pieces**. Either side may be at the bottom.
2. **Read a position.** Show the position, take a photo or pick a screenshot, then tap **Read Position**.

Taking a photo:
- Point the camera at the board, holding the phone straight in front of the screen. When the board is found, a green grid snaps onto it. Hold still and tap **Capture**.
- If white pieces on light squares fade away, slide **Brightness** left. Tap the preview to focus somewhere else.
- After capture (or picking an image) the board is found again in the picture. Check that the grid sits on the squares; if it doesn't, drag the four corners onto the board's corners.

On the result screen:
- **Position** shows what was read; **Scan** shows the straightened, cleaned-up picture it was read from.
- **Picture shows the board from Black's side** is set automatically; flip it if the board came out upside down.
- **Swap Colors**: while it's on, tap any piece whose color is wrong to switch it between white and black. Tap **Done Swapping** when finished.
- **Use Position** loads it into the editor (it needs exactly one king of each color). Fix any other misread squares, side to move and castling there.

Tips: photograph the screen straight on, with the board filling most of the picture, and avoid glare.

---

## Evaluation Bar

The bar on the left of the board shows who is better: the white part grows from White's side of the board. The number at the better side's end is the advantage in pawns, or `M3` for mate in 3. The bar flips with the board.

The bar uses a **second chess engine** on its own port, so analysis never slows down the engine you play against. It can be **any UCI engine**: Stockfish, Lc0, Berserk, and so on. Start it in Termux alongside the main bridge, for example in another tmux window:

```bash
socat TCP-LISTEN:2223,reuseaddr,fork EXEC:stockfish
```

To use another engine, enter its command or path in **Settings** → **Eval Engine** (e.g. `lc0` or `~/engines/berserk`). Settings then shows the matching bridge command, ready to copy.

- The bar turns grey when nothing is listening on the eval port. Start the bridge and make a move, and it picks up again.
- Change the port, or turn the bar off, in **Settings** → **Show Evaluation Bar** / **Eval TCP Port**.
- Engines without the MultiPV option still work: only the "only good move" case of **Great** needs it, so you may see fewer Great moves.
- The eval bridge is optional: the game works without it.

### Let the Reviewer Engine Play (rarely needed)

If Stockfish is about to play, or has just played, a move you think is poor, the reviewer engine (the one on the eval port) can play that move instead. **Tap Stockfish's player card** above the board, then **Reviewer Plays**.

- **Right after Stockfish moved:** its move is taken back and the reviewer engine plays instead. If the reviewer engine picks the same move, you're told so.
- **While Stockfish is thinking, or it's Stockfish's turn:** Stockfish's search is stopped and the reviewer engine plays.
- The reviewer engine thinks to depth 20 or for 6 seconds, whichever comes first.
- If the reviewer engine can't be reached, Stockfish's move is kept, or Stockfish plays as usual.

---

## Move Classification

Every move, yours and Stockfish's, gets a label once the eval bridge has analysed it. It is shown as a badge on the moved piece, next to your name (e.g. **Nf3 is a blunder ??**), and as the colour of the move in the move list.

| Label | Badge | Meaning |
| ----- | ----- | ------- |
| **Brilliant** | `!!` | A good piece sacrifice: best or nearly best, not leaving you in a bad position, and you weren't completely winning without it. |
| **Great** | `!` | Best or nearly best, and critical: turns a losing position into an equal one, an equal one into a winning one, or is the only good move. |
| **Best** | ★ | Stockfish's top move. |
| **Excellent** | ✓ | Loses almost nothing compared with the best move. |
| **Good** | ✓ | A small loss compared with the best move. |
| **Book** | 📖 | Follows a line in the opening book. |
| **Inaccuracy** | `?!` | A noticeably weaker move. |
| **Mistake** | `?` | A clearly bad move. |
| **Miss** | ✗ | Your opponent's mistake gave you a chance (e.g. to win their queen) and you let most of it slip, even if your move still improved your position (e.g. you won a knight instead). |
| **Blunder** | `??` | A move that throws away the game or lots of material. |

Labels follow chess.com's help article *How are moves classified?*. Excellent through Blunder depend on how much the move lowers the mover's winning chances compared with Stockfish's best move: up to 2%, 5%, 10% and 20%, then Blunder. Losing a pawn when you are far ahead costs much less than losing one in an equal position. A position counts as winning at about +2 pawns or more and losing at about −2 or less. Chess.com also adjusts for the player's rating, but its formula is not published, so Chessy judges everyone the same way. Turn labels off in **Settings** → **Classify Moves**. They use the same eval port as the evaluation bar.

---

## Opening Studio (Record & Train)

The Opening Studio (formerly the separate **GambitStudio** app) lets you build opening files by playing moves on the board, and practise them. Everything you record goes straight into Chessy's opening book, so Stockfish can play it, with no export or import needed.

Open it from **My Gambits** → **Opening Studio: Record & Train**, or tap **Train** on an opening in the list to open that opening.

### Recording lines

1. Open the Studio from **My Gambits** (or pick **Create New Opening File** from its switch-file menu), enter a name and choose the side the opening is for (**White** or **Black**). This is the side Stockfish plays from the book.
2. Play moves for both sides on the board.
3. Tap **Save Line** when the line is done.

To branch, tap **Undo** to step back to the move where you want to branch (the status shows **BRANCH POINT**), play a different move and tap **Save Line**. Earlier lines are kept. Tap **New Line** to go back to the starting position.

### Training

- The Studio auto-plays the recorded moves for the opening's side. You play the other side.
- When more than one recorded move is available, each one is shown as a chip. Tap a chip to play it.
- Tap the **Auto-Play** button to pause automatic moves and play both sides yourself.

| Badge | Meaning |
| ----- | ------- |
| **IN FILE** | The moves so far are recorded in the file. |
| **TRANSPOSITION** | The position is recorded in the file, but you reached it by a different move order. |
| **BRANCH POINT** | You stepped back with Undo. Play a new move to branch, or tap a chip. |
| **LINE COMPLETE** | You reached the end of a recorded line. |
| **NEW LINE** | The position is not in the file. Play moves and tap **Save Line** to record it. |

### Transpositions

The Studio remembers every board position in the opening file. If you reach a recorded position through a different move order (for example `1. Nf3 Nc6 2. e4 e5` instead of `1. e4 e5 2. Nf3 Nc6`), training continues from the recorded moves, and **Save Line** saves your move order together with every recorded continuation from that position.

### When the opening's name shows

An opening's name stays hidden until the game reaches a set position, so it doesn't give the opening away early. It counts however you got there, move order included. Until then, Stockfish's status shows "book move".

- By default the name shows once the opening's main line has been played.
- To change it, play to the move you want in the Studio and tap **Name Shows From Here**. The line under the board shows where the name starts, and **♟ name** once you've reached it.
- Or write it in the file, as moves from the start or as one numbered move of a line in the file:

```
# Shows from: 1. e4 e5 2. Nf3 Nc6 3. Bc4
# Shows from: 3. Bc4
```

### File headers

A gambit file can start with these lines. Chessy keeps them at the top whenever it rewrites the file, and writes the name and side into files it exports.

```
# Name: Scotch Gambit
# Side: White
# Shows from: 4. Bc4
1. e4 e5 2. Nf3 Nc6 3. d4 exd4 4. Bc4
```

**Load File** in the gambit editor fills in the name and side from them.

### Importing a folder

In **My Gambits**, tap **Import Folder** and choose a folder. Every `.txt` file in it, and in its subfolders, is read.

1. A list of the gambits found opens, all ticked. Untick any you don't want, or use **Select All / Select None**, then tap **Import**. Gambits you already have are marked **(updates existing)**.
2. Each file becomes one gambit, named by its `# Name:` line, or else after the file (`scotch_gambit.txt` becomes Scotch Gambit).
3. The side comes from a `# Side:` line, or from "white" or "black" in the file or folder name (for example `black/budapest.txt`). If some files don't say, you're asked once which side they're for.
4. A summary shows what was added, updated and skipped, and why.

A file named like a gambit you already have updates that gambit instead of adding a copy, so you can re-import the same folder after editing it.

### Moving files from GambitStudio

Files from the old GambitStudio app don't move over automatically. In GambitStudio, export your openings as `.txt` files into one folder, then in Chessy open **My Gambits** → **Import Folder** and pick that folder. To add just one, use **+ Create Gambit** → **Load File**.
