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

        // ice king buffs
        gameData.suits[16].Health_Rating = '5';
        gameData.suits[16].Speed_Rating = '4';
        gameData.suits[16].Health = '200';
        gameData.suits[16].Run_Spd_Adj = '5';
        gameData.suits[16].Roll_Spd = '75';
        gameData.suits[16].Roll_Rcvy = '0.3';
        gameData.suits[16].Jetpack_Spd_Adj = '3';
        gameData.suits[16].Jetpack_Vrt_Spd = '27';
        gameData.suits[16].Airdash_Spd_Max = '140';
        gameData.suits[16].Airdash_Dst_Max = '35';
        gameData.suits[16].Airdash_Sbd_Rt = '2';
        gameData.suits[16].Jump_Vel = '1';
        gameData.suits[16].Acc_Grnd = '15';
        gameData.suits[16].Acc_Air = '13';
        break;
    }
  },
};
