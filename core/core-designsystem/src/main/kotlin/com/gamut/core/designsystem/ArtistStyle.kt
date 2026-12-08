package com.gamut.core.designsystem

/**
 * Layout of the artist page, picked on the Appearance screen (same idea as [AlbumStyle]).
 *
 * - [Classic]: an editorial header with the round portrait beside the name, one small line of facts and a row of
 *   round controls, with vertical tabs on the side.
 * - [Full]: one huge round portrait that nearly fills the width and fades into the page, with the name written at
 *   its bottom, round controls and quiet underlined tabs above one scrolling page. Songs and albums show a short
 *   preview with a "Show all" button that opens the full list on its own tab.
 * - [Showcase]: a centred header with one capsule of controls, then the albums as a short carousel of big covers
 *   (with "Show all" at its top right) and the songs as a numbered table with a "Show all" button; both open the
 *   whole list in a panel. Latest releases and similar artists are stacked below on one page.
 */
enum class ArtistStyle { Classic, Full, Showcase }