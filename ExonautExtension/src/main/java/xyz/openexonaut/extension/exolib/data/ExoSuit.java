/*
 * SPDX-FileCopyrightText: 2024-2026 OpenExonaut Contributors
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package xyz.openexonaut.extension.exolib.data;

import com.fasterxml.jackson.databind.*;

import xyz.openexonaut.extension.exolib.resources.*;

public class ExoSuit {
    public final String Name;
    public final ExoMod WeaponMod;
    public final String Show;
    public final float Health;
    public final float Regen_Speed;
    public final float Regen_Delay;
    public final float Timer_Boosts;
    public final float Timer_Sp_Weps;
    public final float CoolDown_Sp_Weps;

    public ExoSuit(JsonNode node) {
        this.Name = node.get("Name").asText();
        this.WeaponMod = ExoGameData.getMod(node.get("WeaponMod").asInt());
        this.Show = node.get("Show").asText();
        this.Health = (float) node.get("Health").asDouble();
        this.Regen_Speed = (float) node.get("Regen_Speed").asDouble();
        this.Regen_Delay = (float) node.get("Regen_Delay").asDouble();
        this.Timer_Boosts = (float) node.get("Timer_Boosts").asDouble();
        this.Timer_Sp_Weps = (float) node.get("Timer_Sp_Weps").asDouble();
        this.CoolDown_Sp_Weps = (float) node.get("CoolDown_Sp_Weps").asDouble();
    }
}
