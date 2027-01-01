# Patch details

How each patch works, and its settings (under **Settings → rif patches** in the patched app). For a summary, see the [README](README.md).

All patches target **rif is fun 5.6.22**. rif is R8-obfuscated, and the free (`com.andrewshu.android.reddit`) and golden platinum (`com.andrewshu.android.redditdonation`) builds are obfuscated independently: same code, different class and member names. Patches find their targets by shape (signatures, strings, call patterns) or through the per-build symbol table `RIF_BUILDS` in `patches/src/main/kotlin/app/revanced/patches/rif/shared/Rif.kt`.

## Disable ads

*Free app only; golden platinum has no ads.*

Removes AppLovin native feed ads, banner ads, and image/album-viewer ads, so no ad slots render and no ad-network requests are made:

- Forces the feed's ad-slot gate (the only place native-ad placeholders are inserted) and the `isAdsEnabledAndUnblocked()` checks to `false`.
- No-ops the native-ad, banner and album-viewer ad loaders.
- Keeps the album viewer from wrapping its images in the ad-inserting adapter.

While *Block ads* is on, it also tidies rif's own ad settings:

- Hides *Ads & pro features* and *Hide ads (reddit premium)* in General settings, and *Revoke data consent for ads* in Security & privacy (also from settings search). *Ads & pro features* is rif's whole pro switch (tablet layout, moderator features, themes, history sync), so it is kept on.
- Removes the empty strip a bottom-ad theme leaves at the bottom of the screen.
- Switching *Block ads* on turns the pro switch back on at once. Switching it off later only brings rif's ads back: the pro switch stays on, and rif's ad rows show again.

The patch also drops "Requires ads enabled" from the summaries of rif's pro settings, which would point at a hidden switch.

Setting: *Block ads*.

## Inline comment images

Shows images, GIFs, videos, tables, and polls in comments and text posts inline.

**Polls**

- rif doesn't know Reddit polls: a poll post showed only its text and a "View Poll" link, which opened rif's browser and bounced straight back to the post. Now the post's page shows the poll under its text: the number of votes, when it ends (or that it has ended) and an empty bar per option. Once Reddit shares the results (the poll has ended, or you voted), each bar fills, with the option's percentage and vote count, and your own vote gets a ✓. Once the poll has ended, the winning option (or options, on a tie) is in bold with a stronger bar. While the poll is open and you haven't voted, a last line reads "Tap to vote (open in browser)".
- Read-only: voting isn't possible from rif. Tap the poll to open it in your default browser (never rif's own, which would bounce back to the post), to vote or see the results there. Back in rif, the poll is loaded again, so your vote shows.
- The browser opens the post at `reddit.com/R/<subreddit>/comments/<id>/`: Reddit's own `/poll/` link redirects to a post address rif claims, and browsers such as Firefox hand that back to rif. This relies on Reddit serving the capitalised `/R/` address (checked November 2026).
- The "View Poll" link is hidden while the poll shows (setting *Hide poll links*). Off: it reads "View Poll in Browser" and opens the poll in the browser too. If the poll can't be loaded, the link stays.
- The poll comes with the post rif loads anyway, so opening one makes no extra request; returning from the browser makes one small request. With Fix share links, a poll link anywhere else (in a comment, another post) opens the poll's post.
- Polls are always shown.

**Tables**

- A markdown table is drawn in place of rif's "[View formatted table]" link and its plain-text cells: thin borders, bold header row, left/center/right alignment, links in cells (tap one to open it like any link). A table wider than the comment scrolls sideways (drag it; a fade shows which side has more): columns keep their width, words are never broken, and one very long cell wraps once its column is about screen wide. With *Scroll wide tables* off, columns shrink to fit instead and long words break. Tap the table anywhere else to open rif's zoomable popup.
- Works with Inline images off. Settings: *Inline tables*, *Scroll wide tables*.

**Images**

- Direct image links (i.redd.it, preview.redd.it, `.jpg` `.png` `.webp` `.gif` …), animated **GIFs and WebP**, **Giphy** (by id), and common hosts resolved through their `og:image` tag (imgur pages, reddit galleries, redgifs, gfycat, Tenor, imgflip).
- Bare links, and Reddit-app `[gif]` markers, are replaced by the image (setting *Hide bare image links*; off: the link text stays and the image goes on the line below). `[text](url)` links keep their text, with the image on the line below.
- Multi-image **imgur albums** (listed through imgur's API with rif's client ID) show an "n/x" badge and ◀ ▶ buttons: tap the left or right third of the image to cycle through the album, or the middle to open it in rif's album viewer.
- Images shrink to fit indented replies.
- Long pressing an image, video or table selects its comment, like tapping the comment's text (only the kinds that are switched on).

**Videos**

- Comment videos (`reddit.com/link/…/video/…/player`), v.redd.it links, and imgur `.gifv`/`.mp4` play inline, muted and looping (or tap-to-play). A bare video link is replaced by the video (setting *Hide bare video links*; off: the link text stays and the video goes on the line below); `[text](url)` links keep their text.
- A thin progress line over the bottom edge of a video that has started shows how far it is, while its controls are hidden (setting *Video progress bar*). With the new controls it is also their seek bar, so it shows whenever they do.
- Reddit videos are read from their DASH manifest: the largest rendition up to 480p plays inline, the smallest supplies the still frame, and the separate sound file plays alongside (kept in sync) once unmuted.
- Tap a video for controls, tap again to hide them. With *New player controls* (on by default) they are round buttons over the video: play/pause (replay at the end) in the middle; mute, loop (on by default) and full screen bottom right; the time bottom left; share, copy and hide top right. Drag anywhere along the bar at the bottom edge to seek: the position moves by the distance dragged. On small videos, what doesn't fit is left out (first the times, then loop; share and copy before hide).
- With *New player controls* off, the controls are like rif's own player's, built from rif's own icons and colors: back to start, play/pause, repeat (on by default), sound, seek, and full screen, plus a hide button at the top right.
- Full screen opens rif's player at the same position, repeat and sound settings.
- The video is drawn by a `TextureView` laid over the space the text reserves for it, in the frame rif wraps comment and post bodies in. Players are released while scrolled away or while rif is hidden (e.g. the phone is locked), and restored where they were.

**Tap to show, and hide**

- With *Tap media links to show them inline* on, tapping an image or video link whose kind is switched off shows it inline, in comments and post bodies (not in feed previews). A link that turns out not to be media opens as usual.
- Buttons on inline media (setting *Inline media buttons*):
  - *Tap media* (default): tapping an inline image or album, in a comment or a post body, shows four round buttons, like those of the new player controls, inside its corners instead of opening rif's link popup: hide (top right), open (bottom right), and share and copy (bottom left). Open, share and copy do what GO, SHARE and COPY do in the popup. The buttons stay until that image or other media is tapped, or the image scrolls off screen. Nothing moves when they appear. An album's arrows keep working, and its counter moves aside for the hide button. An image the four buttons don't fit in opens the popup. A video's share, copy and hide buttons come with its controls (hide only, with the classic controls).
  - *Selected comment*: the images, videos and albums of the selected comment have a hide button inside their top-right corner (not in post bodies), and a tap on an image opens rif's popup. An album's counter moves aside here too. A video's controls show its buttons in post bodies too. With the classic controls, on a video too low to hold both, the hide button is away while the controls show.
  - *Off*: no buttons; a tap on an image opens rif's popup.
  - With *No buttons on small media* (on by default), media shown under about 64 dp wide or high, such as emoji, gets no buttons and opens the popup.
- Hiding media puts its link back; tap the link to show it again, without reloading. Hidden media stays hidden while scrolling, until the comments are reloaded. Hiding a video stops it.

Settings, in order: *Inline images*, *Hide bare image links*, *Inline album navigation* (off: no arrows, an album works like a single image), *Inline videos*, *Autoplay inline videos*, *Hide bare video links*, *Video progress bar*, *New player controls* (on by default; off: rif's style), *Tap media links to show them inline* (off by default; greyed out while images and videos are both on), *Inline media buttons* (*Tap media*, *Selected comment* or *Off*), *No buttons on small media* (greyed out while the buttons are off), *Hide poll links*, *Scale inline media to fit*, *Limit inline media width* and *Limit inline media height* (off by default), each with a *Max width (% of screen)* / *Max height (% of screen)* slider, *Inline tables*, *Scroll wide tables*, *Long press media to select comment* with a *Long press delay (ms)* slider. Images, videos and tables are independent: with images off, video links still play inline and image links stay plain, and an imgur album is only fetched (showing a placeholder) if Inline videos is on. Earlier versions needed Inline images for videos: on the first start after updating, Inline images off also switches Inline videos off, once. The image and video sub-settings are greyed out unless their kind is on, the size settings and *Inline media buttons* unless images or videos is on, and long press unless images, videos or tables is on; tap to show counts as both kinds for all of these (updated live, by `RevancedSettingsFragment`).

How it works: images are fetched and embedded on rif's background thread, when it renders a comment or post body (before it's shown). A hook after each body `setText` then starts GIFs and adds video overlays on the main thread.

## Fix comment video links

Makes videos posted in comments play in rif's video player instead of failing with "error retrieving Reddit video metadata".

rif resolves a `reddit.com/link/{id}/video/{mediaId}/player` link by looking `{id}` up as a post. For a video posted in a comment, `{id}` is the comment, and Reddit's API exposes no media for comments, so the lookup always fails. The streams themselves are public at `v.redd.it/link/{id}/asset/{mediaId}/`; when rif's lookup comes back empty, this patch builds rif's video object pointing at them, and rif plays it like any other Reddit video. Inline comment images brings this along, because full screen on an inline comment video opens the same link.

## Fix imgur albums

Fixes imgur albums crashing or failing to load when patched alongside the official ReVanced rif patches.

The official patches move album loading from rif's defunct proxy to imgur's v3 API. This patch fixes the crash (or bounce back a page) caused by an invalid `String.concat` call in that code, and sends rif's imgur client ID with album requests, which the proxy used to add, so they aren't rejected as anonymous. It also makes album links with a title in them (`imgur.com/a/my-trip-AbC123x`) open; rif used the title as part of the album's id. Without the official patches, that code isn't present and this patch changes nothing.

## Fix YouTube videos

Fixes the built-in YouTube player.

Without it, YouTube links opened in rif show a black player and "There was an error initializing the YouTubePlayer (Error code: 0)". rif's YouTube player library tells YouTube the embed comes from `https://www.youtube.com`. YouTube now rejects embeds unless that origin is `https://` plus the app's package name. This patch sends the app's own origin instead, the same fix as newer versions of the library.

## YouTube player controls

Double-tap to seek, hold for 2x speed, and speed and captions controls in the YouTube player.

rif's YouTube player has no controls of its own beyond a play button, seek bar and full screen. This patch adds:

- **Double-tap** the left or right half of the video to skip back or forward 10 seconds, with a rewind or fast-forward icon and the time skipped. Keep tapping to skip more. A single tap still shows or hides the controls.
- **Hold** the video to play at 2x speed until you let go.
- A **settings button** (top right, with the controls) opening a popup like rif's own video player's: playback speed and captions on or off.
- Captions are the same size in portrait and landscape, and sit above the bottom controls when the video leaves room for it (the picture is never resized; no lift in landscape). The settings decide for every video; a choice in the popup lasts for that video only. The screen stays on while a video plays, a tap on a finished video replays it, and the controls keep clear of rounded screen corners and cutouts.

Settings (YouTube category, all off by default): *Captions on by default: landscape*, *vertical* and *Shorts*. A `youtube.com/shorts` link uses the Shorts setting, a video known to be vertical the vertical one, anything else the landscape one.

How it works: rif puts the YouTube player library's control overlay over the embedded player. A hook where the overlay is attached adds the gestures, the feedback icons and the settings button, and drives the embedded player through its JavaScript API. A hook on the player's state callbacks keeps the screen on and swaps the play button for a replay tap at the end. A second hook adds the `cc_lang_pref` captions playerVar to the player options when one of the three captions settings is on; the state hook also applies the setting at the start of each video (YouTube remembers the viewer's last caption choice) and sets the caption size from the player's size. To lift captions it shrinks the iframe element from the player page by the spare room around the video; the video's shape comes from YouTube's "original aspect ratio" thumbnails (unknown means no lift). Video quality can't be chosen: YouTube's embed ignores it.


## Fix share links

Opens Reddit share links (reddit.com/r/…/s/…) directly in rif instead of bouncing through the browser, and fixes reddit.com/media image links and poll links.

Poll posts end with a "View Poll" link (`reddit.com/poll/…`) that rif opens in its browser, which Reddit sends back to the post, opening it a second time. On the poll's own post it now opens in your default browser instead (Inline comment images shows the poll there and handles its own link); from anywhere else it opens the post. Without Inline comment images, poll links always open in your default browser. If you've chosen the external browser for such links ("Prefer external browser" or "External browser URLs"), they still open there, at the same address as a tap on the poll (Inline comment images, Polls), so the browser doesn't hand them back to rif.

`reddit.com/media?url=…` links wrap an image. rif mistakes them for a link to the post with the id `media`, an unrelated r/funny post, so the image never opens. This patch opens the wrapped link instead.

`matrix.redditspace.com/_matrix/media/…` image links have no file extension, so rif opens them in its browser, where Reddit's redirects can end at the same r/funny post. This patch looks up the image behind the link and opens that. With Inline comment images on, these links show inline too.

Reddit's "Share" button now produces links like `reddit.com/r/sub/s/AbC123`. rif doesn't recognise them as Reddit links, so it opens them in its in-app browser; Reddit redirects that to the post, which rif then opens as a second screen on top of a blank browser, so Back lands on the blank page. This patch looks up where a share link points (a quick lookup, remembered while rif runs) and gives rif the post's address instead, so it opens like any other post and Back returns to where you were. It covers links tapped inside rif and links opened from other apps. `np.` and `old.` links work too. If a link can't be resolved (offline, Reddit refuses), rif behaves as it did before.

No settings.

How it works: a hook at the top of rif's link router resolves `/r|u|user/{sub}/s/{code}` links on a background thread (HEAD request, redirects followed by hand, tracking parameters removed) and calls the router again on the main thread with the result. A second hook at the start of `MainActivity`'s VIEW-intent handling does the same for `/r/` links from other apps, then starts a fresh `MainActivity` on the post and finishes the blank one.

## Fix history import

Makes **Settings → Backup → Import settings** restore the history from a backup made with **Export settings and history**, and renames the entry **Import settings and history** ("WARNING: Will overwrite ALL settings. Importing history optional."). Imported history is added to the current history; nothing is removed.

rif's export puts the history (`browserhistory.db`) in the backup, but its import skips it, so the history was silently lost. The history decides which posts show as read (dimmed titles), so after moving to a new phone every post you had opened looked unread. With this patch those posts show as read again. Posts that are already in the current history are left as they are; the rest are added, with their last-opened time. A backup made with plain **Export settings** has no history, and importing it works as before. If the history in a backup can't be read, the rest of the import still goes through.

Contributed by Arnaumes. It replaces their separate "Import history" patch, which isn't needed with this bundle; using both is harmless, because both only add missing history.

No settings.

How it works: the entry's title and summary are rif's own strings, replaced in English (other languages keep rif's text). A hook in rif's import task, right after it reads each zip entry's name, calls the extension. For `browserhistory.db` the extension copies the entry to a temporary file in the cache folder (at most 512 MB, and it must start with the SQLite header), opens it read-only through its own connection, and adds every URI that rif's history doesn't have yet, in one transaction through rif's own database helper (so it never fights rif for the lock). It then tells rif's screens the history changed and deletes the copy. Any failure is logged and ignored, and rif's own import carries on. The extension is based on Arnaumes' patch ([github.com/Arnaumes/revanced-rif-import-history](https://github.com/Arnaumes/revanced-rif-import-history), GPL-3.0).

## Repair broken gallery images

Shows the images of Reddit galleries that fail to load with "Error loading gallery" because Reddit marks some of their images as failed.

For some galleries Reddit sends `{"status":"failed"}` with no size for every image, and rif rejects the whole gallery when any image has no size. The images themselves are still on `i.redd.it`. This patch finds each failed image there (a quick lookup per file type, the last type that worked first), gives rif a normal entry for it, and drops images that can't be found. A gallery with nothing wrong is not touched and makes no lookups. If no image can be found, rif shows its usual error.

No settings.

How it works: a hook at the start of rif's gallery response parser (which runs on a background thread) reads the JSON, and for a gallery with an image that has neither a source size nor a preview, rewrites it before rif parses it. Any failure hands rif the original response.

## Keep reply box above keyboard

Keeps the text you type in the reply box above the on-screen keyboard.

rif's reply box is a floating dialog as tall as its text. The box doesn't learn that the keyboard is open, so after a few lines it grows down behind the keyboard and the text you are typing disappears (pulling down the notification shade and back sometimes refreshed it). This patch keeps the box in the space above the keyboard, where it scrolls instead of growing. The box looks the same; only the comment reply box is changed (modmail dialogs are not).

No settings.

How it works: a hook right after rif's dialog base class sets the dialog window's soft input mode (in `onStart`) calls the extension, which, for a dialog containing both the `scrollview_frame` and `quote_parent` views (only the comment reply box has both; the modmail dialogs share `scrollview_frame`), sets the window's height to `MATCH_PARENT` (keeping its width) and, on every layout pass, sets the bottom padding of the dialog's content view to the height the keyboard covers (from `getWindowVisibleDisplayFrame`). rif's own layout (the box centred in a full-size root, its contents in a `ScrollView`) then caps and scrolls the box above the keyboard.

## Fix broken markdown links

Repairs markdown links Reddit renders wrongly, like `[name](u/name)` and links with parentheses, and hides stray placeholder characters.

Reddit's markdown renderer rejects a link whose target has no scheme and no leading slash, such as `[Spez](u/spez)` or `[the sub](r/AskReddit)`. It sends the source as plain text with only the `u/…` and `r/…` pieces underlined, so rif shows the brackets and parentheses. (New Reddit shows these as links, so authors don't notice.) This patch turns each such link into its label, as one link to the user or subreddit, which opens like rif's other username and subreddit links and appears once in the links list. Only `u/name` and `r/name` targets (with or without a slash in front or behind) get this repair; other targets, such as `[x](example.com)`, and text in code are left alone.

Reddit also cuts a link whose URL contains parentheses, such as `[Mercury](https://en.wikipedia.org/wiki/Mercury_(planet))`, at the first `)`, leaving the rest as a stray `)` after the label. The patch moves that `)` back into the link. It also hides the stray `￼` placeholder character some comments start with. Works in comments, text posts and messages.

No settings.

How it works: a hook in rif's body renderer, after the body's HTML becomes styled text and before rif turns its link spans into tappable links, calls the extension. It first removes stray U+FFFC characters, then finds `[label](target)` where the target is `u/name` or `r/name` and Reddit has underlined the target (which also excludes code), replaces the whole text with the label, drops the underlines inside it and puts one link on the label. For each link whose URL has more `(` than `)`, it moves up to that many `)` from right after the link into the URL. Any failure leaves the body as it was.

## Hide blocked mod comments

Adds a setting to hide distinguished (mod and admin) comments from blocked users.

rif already hides a blocked user's comments, but not a distinguished one such as a moderator bot's pinned comment. With **Hide blocked users' mod comments** on (Settings → rif patches → Blocked users; off by default), those comments disappear too, together with the replies under them, like rif's own blocked-user filter. A comment opened on its own (its permalink) and comments in subreddits you moderate still show.

How it works: Reddit does not mark a blocked mod's comment as a blocked author's; it sends `unrepliable_reason: NEAR_BLOCKED` instead. A hook in rif's blocked-comment filter asks the extension first, passing that flag and the `distinguished` value. When the setting is on and both apply, rif goes straight to its own permalink and moderator checks.

## Reddit image hosting

Uploads images, GIFs and videos for posts to Reddit instead of imgur, and posts them as native image and video posts.

rif's Image tab on the Submit screen uploaded to imgur, which no longer works for everyone. With this patch the tab (renamed "media") works as before (pick, confirm, progress, submit), but the file goes to Reddit's own hosting and the post is a real image post (`i.redd.it`) or video post (`v.redd.it`), not a link. The picker offers images and videos; the confirm dialog and the form's thumbnail show a frame of a video. Images over 20 MB are still shrunk first; GIFs and videos are never resized or re-encoded (Reddit's own size limit applies; videos up to 1 GB). A video's thumbnail is its first frame, uploaded as a second file. The tab's texts no longer mention imgur. One file per post. If the subreddit doesn't allow that kind of post, Reddit's message is shown and the form stays filled.

Comment replies get an image button too: in the formatting bar (when "show formatting" is on), after the link button. It picks a PNG, JPEG, WebP or GIF, and puts a marker like `![img](photo.png)` in the text, as its own paragraph, where you can move or delete it. When the reply is sent the file is uploaded to Reddit (a still image over 20 MB is shrunk; a GIF is never re-encoded, 100 MB at most) and the comment is posted with the image inline; everything else in the text keeps its formatting. Reddit allows one image or GIF per comment, so a second pick is refused. The button is not in private-message replies and edits, and a subreddit that doesn't allow images or GIFs in comments gets a short message instead of the picker. If anything fails the text stays in the dialog.

Post bodies get the same button, in the formatting bar of the Submit screen (on every tab: text, link and image posts, and videos on the media tab) and of the edit dialog of any post. Any number of images and GIFs can go in the body, each as its own paragraph. Reddit only processes images that rif attaches to a post as markdown `![img](<id>)`, and even then they stay on "Processing", so after the post is made rif edits it once: each image becomes a plain `https://i.redd.it/...` link in the body. Rif shows the images inline (with "Inline comment images"); other apps and old Reddit show links. If that edit fails after a few tries, the post stays up and a message says its images may show as "Processing" until you edit it. An edit that adds an image sends every image the post has again (an edit that attaches images deletes the ones it leaves out), including every `i.redd.it` link in the body; if Reddit refuses that because a link is somebody else's, the edit is sent again without the links it can't vouch for, and if it is still refused Reddit's message is shown and the dialog stays.

The submit page's hint "text on link posts cannot be edited after submission" and the "Edit anyway?" question before editing a link, image or video post's text are gone: such text can be edited.

No settings.

How it works: the picker and preview decoder get small hooks, then four more. The picker's intent also accepts `video/*`; the preview decoder returns a frame for a video (and rotation is skipped for videos). The body of rif's imgur uploader task is replaced by a call into the extension, which asks Reddit for an upload lease (`/api/media/asset.json`, with rif's own sign-in token), posts the file to it and returns the asset URL for rif's URL field. The 10 MB checks (the confirm branch, the dialog's warning, the size state and the resize target) become 20 MB, and for GIFs and videos "needs resize" is always false. A video is streamed from the device as it is; its bucket comes from the lease. `SubmitTask`'s form parameters turn a link post to one of our asset URLs into `kind=image`, or `kind=video` with `video_poster_url` for a video; an asset that was already posted once (a retry after an error) is uploaded again (video and poster), because a reused asset makes a broken post. Reddit answers an image or video post with no post in it, so the reply is read, the extension listens on the upload's websocket for the new post and, if nothing comes, the user's newest posts are polled for the `i.redd.it` / `v.redd.it` id (up to 30 s, videos 60 s; for a video also the same title posted since) and rif gets a normal reply with the new post's address.

## Post to profile

Adds a **MY PROFILE** button to the Submit screen, on the same line as PICK SUBREDDIT, under the "choose a subreddit" field.

Reddit profile posts are posts to the hidden subreddit `u_<name>`, which rif accepts when typed in but never mentions. The button fills `u_<your name>` into the field, exactly as picking a subreddit does, so the rules and flair refresh as for any subreddit. It uses the account that is active when you tap, and is hidden when you are logged out. It is on all three tabs (link, text, media), which share the field.

It also adds **Submit** to the 3-dot menu of your own profile, just above Inbox (as on the front page). It opens the Submit screen with `u_<your name>` already in the "choose a subreddit" field, as if MY PROFILE had been tapped. It is hidden on other users' profiles and when you are logged out.

No settings.

How it works (profile menu): a resource patch adds a hidden `Submit` item (rif's own `submit_link` string) before `menu_inbox` in `res/menu/profile.xml`. Two hooks in the profile menu provider (`user.c$c`): in the prepare method, rif's own `username.equalsIgnoreCase(q0())` result is remembered and, at the method's end, decides whether the item is shown; the start of the item handler takes the tap, reading the account name then, and starts `SubmitActivity` with the `subreddit` extra set to `u_<name>`, which is what rif's own Submit entry does with the current subreddit.

How it works (submit page): the patch moves PICK SUBREDDIT into a row (in both `submit_fragment` layouts) with a copy of itself that says "my profile", hidden at first, so the two look identical. A hook at the end of the Submit fragment's `onCreateView` wires the button, and a hook at the start of the method that writes the "posting as" line (called from `onCreateView` and when the account changes) shows or hides it. The name comes from rif's settings (`q0()`), and the fill goes through the fragment method the subreddit picker's result uses, made public for the extension's stub to call.

## Explain Reddit blocks

Shows "Reddit is temporarily blocking requests. Try again in a few minutes." when Reddit's edge refuses rif's requests with its "You've been blocked by network security" page, instead of rif's "Error: forbidden" with no reason.

Applies to feed listings only (front page, subreddits, multis, search). Comments, inbox and profile errors are unchanged, and so are Reddit's JSON errors that say why (private, quarantined, banned, gated). It can't unblock anything; the block is Reddit's and usually clears by itself in a few minutes.

No settings.

How it works: rif's listing loader reads the body of a 403 as JSON, to learn the reason. A hook there lets the extension read the body first (up to 1 MB), check for the block page's text and, if it matches, remember the loader; rif then gets an identical copy of the body and carries on exactly as before. A second hook at the top of the feed fragment's load-error method asks the extension whether this loader was flagged and, if so, shows the clearer toast and skips rif's.

## Fix random subreddit

Makes rif's Random button (the sidebar's subreddit picker) open a random subreddit again. Reddit removed `/r/random` and `/r/randnsfw`, so rif showed "Banned subreddit". The patch asks the redditrand.com API (`api.redditrand.com`, an unofficial third-party service) for a random subreddit and opens that; rif then titles the feed and loads the subreddit as it did when Reddit still redirected.

Each tap sends one plain request to redditrand (your IP address, like any web request; no Reddit token, account or cookies). If redditrand is down or its reply can't be read, nothing is replaced and rif shows its usual "Banned subreddit" error. There is no retry. Links to `/r/randnsfw` use redditrand's NSFW pick.

Setting: **Show randnsfw in sidebar** (Settings → rif patches → Random subreddit; off by default) adds a `randnsfw` row to the subreddit picker, right below Random. It hides along with Random when you switch Random off in the picker's own settings. It opens a random NSFW subreddit the same way. The row doesn't follow rif's NSFW filtering setting (Content filters): with filtering on, the subreddit it opens may not load. A change shows the next time the picker refreshes.

How it works: rif's request base class runs every Reddit request's background step on a worker thread and reads the request URI from one field. A hook at the top of that step lets the extension look at the URI; if it is a listing of `r/random` or `r/randnsfw` (any sort), it makes a blocking request to redditrand (10 s timeout), reads the name from `{"url":"/r/<name>/"}`, and rewrites the URI to `r/<name>` before rif builds its request. The field's `final` flag is removed so it can be replaced. rif's own random mode handles the rest, so refreshing Random picks another subreddit, as it used to. For the row, two hooks in the picker's adapter (found by their shape: the row-id list refill and the label setter): the first adds row id 5 to the list when the setting is on, the second gives id 5 the label `randnsfw`. rif opens `/r/<row text>` on a tap, so the request hook above does the rest.

## Explain processing videos

Shows "Video still processing. Try again in a minute." when you tap a Reddit video (`v.redd.it`) that can't play yet, instead of rif's "Error retrieving reddit video metadata." or "Error determining video format." Nothing is retried; tap again later. A video posted from rif with Reddit image hosting is in this state for its first minute or so, and can stay there for a few minutes.

It covers two cases. A video Reddit hasn't produced yet (the post has no video data; a video that never processes stays like this for good), and a video whose streams Reddit still refuses (HTTP 403) while the data is complete. Any other failure keeps rif's own message, and videos that play are unchanged.

No settings.

How it works: rif's video metadata loader parses the post JSON and returns null when the post has no video yet. A hook there keeps the first 256 KB of the response (rif gets an identical copy), and a second hook replaces the error toast in the loader's null branch: if that body is a post with `is_video` true and no `media`, it shows the message above, otherwise rif's toast. For the second case, a hook at the start of the player's error callback notes, per player, whether the DASH and HLS playlists of the v.redd.it video were answered with 403 (other failures are noted too), and a hook on the toast that ends rif's format-metadata fetch shows the message only when both were refused and nothing else failed. rif's mp4 fallback isn't used for playback (rif builds it as DASH and fails), so a refused video stays unplayable until Reddit serves it.

## Subreddit description fallback

Shows the new Reddit description in a subreddit's info (the sidebar) when the subreddit has no Old Reddit sidebar. rif reads the Old Reddit sidebar and otherwise shows "[This subreddit has not provided a description on Old Reddit.]"; many subreddits only fill in the short description that new Reddit shows, so this patch shows that instead, followed by the subreddit's rules: a "Rules" heading and a numbered list, each rule's title in bold with its explanation below. It is shown like a normal sidebar, links and formatting included, with no label. The rules need a logged-in account; logged out, or if they can't be loaded within a few seconds, only the description is shown. If the subreddit has neither sidebar nor description, nothing changes (rif's own message or empty sidebar). Subreddits with an Old Reddit sidebar are unchanged.

Only the short description is used, not the longer "About community" text of new Reddit (Reddit doesn't give it to rif).

No settings.

How it works: rif's sidebar loader requests `/r/<name>/about.json` and parses it on a background thread; when `description_html` is null it shows its own message (an empty one shows nothing). rif doesn't read `public_description_html` (the short new Reddit description) from the same response. A hook at the start of the loader's response parser lets the extension read the body (up to 2 MB, normally a few KB); if `description_html` is null or empty and `public_description_html` is not empty, the extension copies the second into the first and hands rif the changed copy, so rif renders it with its own HTML renderer on every path (first load and re-render). Before that, it requests `/r/<name>/about/rules.json` from oauth.reddit.com with rif's login and user agent (at most 4 s, reused for 10 minutes) and appends the rules as HTML, escaped the same way as the description. Anything else, or any failure, hands rif the unchanged body (or the description without rules).


## Video download date

Gives a video you save from rif (the download action) the download time as its date, so gallery apps list it among your newest files. Without it, videos from some sites (Redgifs, for one) keep the date they were uploaded or encoded, so a gallery sorted by date taken files them under the old date, or far down the list. Videos from v.redd.it already got the download time from rif, and images are untouched: their dates (like a photo's) are left alone.

No settings.

How it works: rif saves every video except v.redd.it by copying the downloaded bytes unchanged into the gallery's storage, then asks Android to scan the file, which reads the date from the creation time inside the MP4. A hook between the copy and the scan sets that creation time (and the modification time next to it) to now: it finds the `mvhd` box inside the file's `moov` box (which may sit at the end) and overwrites a few bytes in place. The video itself is not re-encoded. A file that isn't an MP4-style video (an image, a GIF, WebM) is left as it is, and on any error the file stays exactly as rif saved it.

## Reduce API calls

Cuts repeated or early requests rif makes to Reddit. Each change has its own setting (Settings → rif patches → Reduce API calls).

- **Check mail in app** (every 5, 15, 30 or 60 minutes; default 15; rif: 5). How often rif asks Reddit for new messages while you use it. "Check mail outside app" (rif's Notifications settings) is unchanged.
- **Sync subscriptions hourly** (off by default). rif re-downloads your subscribed subreddits every time you open the sidebar or a feed screen; with this on, it does so at most once an hour. Subscriptions you change in rif update at once; ones changed on another device can take up to an hour to show.
- **Reuse subreddit details** (on). rif reloads a subreddit's details (such as its subscriber count) on every visit and refresh; with this on, details are reused for 30 minutes. Switching accounts, logging out, or removing or resetting subreddits starts over.
- **Load link subreddits on demand** (on). Opening a post from a link no longer loads the subreddit's feed behind it; the ← arrow loads it when you tap it. Has no effect with Dual pane on.
- **Skip duplicate requests** (on). Skips three repeats: the token refresh and retry after Reddit's permanent "blocked" page (403 HTML, no login challenge) for post and comment lookups, the second load of a profile's details and trophies when a profile opens, and re-fetching a gallery's image list when you reopen the same gallery within 10 minutes (refreshing it always asks Reddit again).

Page size: rif never sends a page size, so Reddit uses your account's "links per page" (rif's reddit web preferences, 1–100; set it there for fewer, larger pages; it saves when you leave that screen). This patch has no setting for it.

How it works: each change is a small hook that calls the extension before rif's own code and falls back to rif's behaviour on any error.

- *Mail:* after a listing loads, rif starts its mail check, which skips itself when the last check was under 5 minutes ago. A hook at that call lets the extension decide first: with 15, 30 or 60 selected it allows the call only when rif's own last-check time (the one the 5-minute rule uses) is that old. The background job ("Check mail outside app") calls the check directly and isn't affected.
- *Subscriptions:* the sidebar and feed screens start the sync through one gate; the hook answers "no" if the last sync (remembered per process, started when rif creates the sync task) is under an hour old.
- *Subreddit details:* the loader's start skips the request when the same subreddit was loaded in the last 30 minutes. rif also stores moderator status and its subreddit list from that reply, so hooks where rif changes the account, clears the moderator flags or deletes subreddits forget what was loaded.
- *Link feed:* when rif opens a post from a link it adds the subreddit feed fragment and the thread fragment; the hook adds only the thread. The ← arrow opens the feed as rif does for a normal visit.
- *Duplicates:* the request error handler skips the token refresh when the 403 is Reddit's block page; the profile's two loader sets are started once; the gallery loader returns a cached result (up to 20 galleries, 10 minutes) and stores each fresh one, except one Repair broken gallery images had to cut short because an image lookup got no answer or was skipped.

## Fix login

Fixes logging in when rif's login screen shows "You've been blocked by network security" instead of Reddit's login page.

No settings.

How it works: rif's login screen is a WebView that identifies itself with the same user agent as rif's API requests (with Spoof client, the spoofed app's). Reddit's website blocks that. A hook right after rif sets it puts back the WebView's own user agent, without the parts that mark it as a WebView, so the login page sees a normal mobile Chrome. API requests, including the one that finishes the login, keep the app's user agent.
