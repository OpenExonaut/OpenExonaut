/*
 * SPDX-FileCopyrightText: 2025-2026 OpenExonaut Contributors
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

module.exports = {
  patchGameData: function (gameData, event) {
    // reduce elite suits price
    gameData.suits[52].Cost = '9999';
    gameData.suits[53].Cost = '9999';
    gameData.suits[54].Cost = '9999';
    gameData.suits[55].Cost = '9999';

    switch (event) {
      case 'halloween':
        // marcy and grim
        gameData.suits[4].Guest = '1';
        gameData.suits[37].Guest = '1';
        break;
      case 'holiday':
        // adventure time suits, but not elite marcy
        gameData.suits
          .filter((suit) => suit.Show === '4' && !suit.Name.includes('Elite '))
          .forEach((suit) => (suit.Guest = '1'));

        // TODO: ice king buffs
        // gameData.suits[16].
        break;
    }
  },
};
