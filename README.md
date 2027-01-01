# revanced-rif-patches

[ReVanced](https://revanced.app) patch bundle for **rif is fun for Reddit** 5.6.22 — both the free app (`com.andrewshu.android.reddit`) and **rif is fun golden platinum** (`com.andrewshu.android.redditdonation`).

This bundle contains many small, independently-toggleable patches. Options for each patch are under **Settings → rif patches** in the patched app.

The Morphe port of these patches can be found [here](https://github.com/MojiRS/morphe-rif-patches).

## Patches

| Patch                             | Description                                                                                                                                    |
| --------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------- |
| **Disable ads**                   | Removes all ads. *Not needed for rif golden platinum.*                                                                                         |
| **Inline comment images**         | Shows images, GIFs, videos, tables, and polls in comments and text posts inline.                                                               |
| **Fix comment video links**       | Makes videos posted in comments play in rif's video player instead of failing to load.                                                         |
| **Fix imgur albums**              | Fixes imgur albums crashing or failing to load.                                                                                                |
| **Fix YouTube videos**            | Fixes the built-in YouTube player.                                                                                                             |
| **YouTube player controls**       | Double-tap to seek, hold for 2x speed, and speed and captions controls in the YouTube player.                                                  |
| **Fix share links**               | Opens Reddit share links (reddit.com/r/…/s/…) directly in rif instead of bouncing through the browser, and fixes reddit.com/media image links and poll links. |
| **Repair broken gallery images**  | Shows the images of galleries that fail to load because Reddit marks some of their images as failed.                                           |
| **Keep reply box above keyboard** | Keeps the reply box unobscured above the keyboard.                                                                                             |
| **Fix broken markdown links**     | Repairs markdown links Reddit renders wrongly, like `[name](u/name)` and links with parentheses, and hides stray placeholder characters.                                        |
| **Hide blocked mod comments**     | Adds a setting to hide mod comments from blocked users (off by default).                                                                       |
| **Reddit image hosting**          | Allows uploading media in posts and comments directly to Reddit for hosting. Replaces rif's broken imgur hosting.                              |
| **Fix history import**            | Makes "Import settings" restore the history from backups made with "Export settings and history".                                              |
| **Post to profile**               | Adds ways to post to your profile: a My Profile button on the submit page and Submit in your profile's menu.                                   |
| **Explain Reddit blocks**         | Shows "Reddit is temporarily blocking requests" instead of "Error: forbidden" when Reddit blocks a feed.                                       |
| **Fix random subreddit**          | Makes r/random and r/randnsfw open random subreddits again, sourced from redditrand.com.                                                       |
| **Explain processing videos**     | Says when a Reddit video is still processing instead of showing an error.                                                                      |
| **Subreddit description fallback** | Shows the new Reddit description and rules in a subreddit's info when it has no old Reddit sidebar.                                           |
| **Video download date**            | Saved videos get the download time as their date in gallery apps.                                                                             |
| **Reduce API calls**               | Various optimizations to reduce the number of Reddit API requests, with minimal impact on functionality.                                      |
| **Fix login**                      | Fixes logins failing with "You've been blocked by network security".                                                                           |

For details on how each patch works and its settings, see [PATCHES.md](PATCHES.md).

## Use with ReVanced Manager

1. In ReVanced Manager, go to **Patches → Pencil button** (bottom right) → **+ Add patches → Enter URL** and add this as the patches URL:

   ```
   https://raw.githubusercontent.com/MojiRS/revanced-rif-patches/main/bundles/stable.json
   ```

   It always points at the newest release, so ReVanced Manager's auto-update keeps the bundle current. To also get release candidates, use `bundles/latest.json` instead.

   (You can also download `patches.rvp` from [Releases](https://github.com/MojiRS/revanced-rif-patches/releases) and add it as a local file.)

2. Add [notBrian2/revanced-rif-fixes](https://github.com/notBrian2/revanced-rif-fixes) in the same way (required to fix galleries and loading more comments):

   ```
   https://raw.githubusercontent.com/notBrian2/revanced-rif-fixes/main/bundles/stable.json
   ```

3. Go to **Apps** and patch **rif is fun 5.6.22** (free or golden platinum; its final release, and the only version these patches support), selecting:
   - **ReVanced Patches - Spoof client** patch
   - **rif patches** (this bundle)
   - **rif fixes** ([notBrian2/revanced-rif-fixes](https://github.com/notBrian2/revanced-rif-fixes))

## FAQ

**Image galleries and loading more comments don't work**

<dl> <dd>
   
Since October 2026, Reddit blocks the requests rif uses for galleries and loading comments. [notBrian2/revanced-rif-fixes](https://github.com/notBrian2/revanced-rif-fixes) fixes this, and should be installed alongside these patches (see instructions above). "Fix Reddit galleries" in notBrian2's bundle and "Repair broken gallery images" in this bundle fix different issues and should be used together.

</dd> </dl>

**Trying to load anything gives an `error: forbidden` popup message**

<dl><dd>
   
Make sure you're logged in and have installed the official ReVanced spoof client patch (use the default RedReader client ID; custom IDs no longer work). Reddit blocks all content for logged out users.

</dd> </dl>

**I keep getting a "Reddit is temporarily blocking requests" error when trying to load content**

<dl><dd>
   
Reddit network security occasionally decides to block requests from rif. It should fix itself after a few minutes. See https://github.com/MojiRS/revanced-rif-patches/issues/7 for more details.

</dd> </dl>

**Trying to view NSFW content gives a "go to reddit to view mature content" popup**

<dl><dd>

Reddit sometimes blocks NSFW content on 3rd party apps unless you're the mod of a NSFW subreddit. The easiest fix is to create your own private subreddit and mark it NSFW.

</dd> </dl>

## Building from source

Requires JDK 17, the Android SDK and a GitHub token with `read:packages` scope (ReVanced publishes its Gradle plugin and patcher to GitHub Packages). Put credentials in `~/.gradle/gradle.properties`:

```properties
gpr.user=<github-username>
gpr.key=<token>
```

Then:

```bash
./gradlew buildAndroid
# output: patches/build/libs/patches-<version>.rvp
```

Use `buildAndroid`, not `build`: ReVanced Manager can't load the bundle plain `build` makes.

## License

GNU General Public License v3.0
