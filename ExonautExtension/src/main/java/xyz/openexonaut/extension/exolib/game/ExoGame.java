/*
 * SPDX-FileCopyrightText: 2025-2026 OpenExonaut Contributors
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package xyz.openexonaut.extension.exolib.game;

import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import javax.swing.*;

import com.smartfoxserver.v2.*;
import com.smartfoxserver.v2.entities.*;
import com.smartfoxserver.v2.entities.data.*;
import com.smartfoxserver.v2.entities.variables.*;
import com.smartfoxserver.v2.util.*;

import xyz.openexonaut.extension.exolib.resources.*;
import xyz.openexonaut.extension.exolib.resources.ExoDB.*;
import xyz.openexonaut.extension.exolib.utils.*;

public class ExoGame extends ExoTickable implements Runnable {
    public final boolean teamRoom;
    public final int timeLimit;

    public final AtomicInteger nextBulletId = new AtomicInteger(1);
    public final AtomicInteger nextGrenadeId = new AtomicInteger(1);

    public final AtomicInteger banzaiHacks = new AtomicInteger(0);
    public final AtomicInteger atlasHacks = new AtomicInteger(0);

    private final Room room;
    private final TaskScheduler scheduler;

    private float queueTime;
    private float gameTime;
    private ExoPeek peek = null;
    private ExoWorld world = null;

    private Map<String, ExoPlayer> tegIDToPlayer = new HashMap<>(8);

    private ScheduledFuture<?> gameHandle = null;
    private ScheduledFuture<?> peekHandle = null;

    private boolean banzaiWon = false;
    private boolean atlasWon = false;
    private int mostHacks = 0;

    private boolean resetPlayerVars = false;

    public ExoGame(Room room) {
        this.room = room;
        this.scheduler = SmartFoxServer.getInstance().getTaskScheduler();
        teamRoom = room.getVariable("mode").getStringValue().equals("team");
        timeLimit = teamRoom ? ExoProps.getTeamTime() : ExoProps.getSoloTime();

        init();
    }

    public int getMapId() {
        return room.getVariable("mapId").getIntValue();
    }

    public boolean playerWon(ExoPlayer player) {
        if (teamRoom) {
            return player.user.getVariable("faction").getStringValue().equals("banzai")
                    ? banzaiWon
                    : atlasWon;
        }
        return player.getHacks() == mostHacks;
    }

    public void init() {
        queueTime = ExoProps.getQueueWaitLeastPlayers();
        gameTime = 0f;
        banzaiHacks.set(0);
        atlasHacks.set(0);

        boolean reinit = room.containsVariable("stop");

        if (reinit) {
            destroy();

            tegIDToPlayer.clear();

            List<RoomVariable> roomVars = new ArrayList<>(ExoEntryUtils.initialRoomVars);
            roomVars.add(new SFSRoomVariable("stop", null)); // delete variable
            setVariables(roomVars);
        }

        world = new ExoWorld(ExoMapManager.getMap(room.getVariable("mapId").getIntValue()), room);

        if (reinit) {
            for (User u : room.getPlayersList()) {
                spawnPlayer(u);
            }
        }

        resetPlayerVars = false;
    }

    public void destroy() {
        if (gameHandle != null) {
            gameHandle.cancel(false);
        }
        if (peekHandle != null) {
            peekHandle.cancel(false);
        }
        if (peek != null) {
            JFrame frame = peek.frame;
            peek.canvas.removeAll();
            peek = null;
            frame.dispose();
        }
    }

    public void spawnPlayer(User user) {
        world.spawnPlayer(user);

        String tegID = (String) user.getProperty("tegid");
        ExoPlayer player = (ExoPlayer) user.getProperty("ExoPlayer");
        if (!tegID.equals("")) {
            ExoPlayer oldPlayer = tegIDToPlayer.get(tegID);
            if (oldPlayer != null) {
                player.rejoin(oldPlayer);
            } else {
                String joinedTegIDs =
                        String.format(
                                "%s%s_", room.getVariable("joinedTegIDs").getStringValue(), tegID);

                SFSRoomVariable joinedTegIDsVariable =
                        new SFSRoomVariable("joinedTegIDs", joinedTegIDs);
                joinedTegIDsVariable.setHidden(true);
                setVariables(List.of(joinedTegIDsVariable));
            }
            tegIDToPlayer.put(tegID, player);
        }

        int imbalance =
                room.getVariable("imbalance").getIntValue()
                        + (user.getVariable("faction").getStringValue().equals("banzai") ? 1 : -1);

        SFSRoomVariable imbalanceVariable = new SFSRoomVariable("imbalance", imbalance);
        imbalanceVariable.setHidden(true);
        setVariables(List.of(imbalanceVariable));

        float queueWaitForPlayerCount = ExoProps.getQueueWait()[room.getPlayersList().size()];
        if (queueWaitForPlayerCount >= 0f) {
            queueTime = Math.min(queueTime, queueWaitForPlayerCount);
            if (room.getVariable("state").getStringValue().equals("wait_for_min_players")) {
                setVariables(List.of(new SFSRoomVariable("state", "countdown")));
                prime();
                gameHandle =
                        scheduler.scheduleAtFixedRate(
                                new Thread(this, String.format("game_%s", room.getName())),
                                0,
                                125,
                                TimeUnit.MILLISECONDS);
            }
        }
    }

    public void removePlayer(User user) {
        world.removePlayer(user);

        int imbalance =
                room.getVariable("imbalance").getIntValue()
                        - (user.getVariable("faction").getStringValue().equals("banzai") ? 1 : -1);

        SFSRoomVariable imbalanceVariable = new SFSRoomVariable("imbalance", imbalance);
        imbalanceVariable.setHidden(true);
        setVariables(List.of(imbalanceVariable));

        if (ExoProps.getQueueWait()[room.getPlayersList().size()] < 0f
                || (teamRoom && (imbalance > 1 || imbalance < -1))) {
            if (room.getVariable("state").getStringValue().equals("countdown")) {
                gameHandle.cancel(false);
                if (queueTime == 0f) {
                    // whoops, too late, carry on
                    gameHandle =
                            scheduler.scheduleAtFixedRate(
                                    new Thread(this, String.format("game_%s", room.getName())),
                                    125,
                                    125,
                                    TimeUnit.MILLISECONDS);
                } else {
                    setVariables(List.of(new SFSRoomVariable("state", "wait_for_min_players")));
                    queueTime = ExoProps.getQueueWaitLeastPlayers();
                }
            }
        }
    }

    public int addTeamHack(boolean banzai) {
        return (banzai ? banzaiHacks : atlasHacks).incrementAndGet();
    }

    public void stop(String reason) {
        setVariables(
                List.of(
                        new SFSRoomVariable("stop", reason),
                        new SFSRoomVariable("state", "stopped")));

        List<User> sortedUsers = new ArrayList<>(room.getPlayersList());
        Collections.sort(
                sortedUsers,
                Comparator.nullsLast(
                        (a, b) ->
                                ((ExoPlayer) b.getProperty("ExoPlayer")).getHacks()
                                        - ((ExoPlayer) a.getProperty("ExoPlayer"))
                                                .getHacks())); // sort by descending hacks
        mostHacks = ((ExoPlayer) sortedUsers.get(0).getProperty("ExoPlayer")).getHacks();
        banzaiWon = banzaiHacks.get() > atlasHacks.get();
        atlasWon = atlasHacks.get() > banzaiHacks.get();

        ISFSObject sendSummaryParams = new SFSObject();

        for (User user : sortedUsers) {
            if (user != null) {
                ISFSObject userSummary = new SFSObject();

                String tegID = (String) user.getProperty("tegid");
                ExoPlayer player = (ExoPlayer) user.getProperty("ExoPlayer");
                int hacks = player.getHacks();
                boolean banzai = user.getVariable("faction").getStringValue().equals("banzai");

                userSummary.putInt("nCaps", hacks);
                userSummary.putInt("nFalls", player.getCrashes());
                userSummary.putInt("nSaves", 0); // UNUSED: does nothing, don't know what it is

                int awardCredits = 0;
                awardCredits = ExoProps.getCreditsParticipation(); // participation
                awardCredits += hacks * ExoProps.getCreditsPerHack(); // hacks
                if ((teamRoom && ((banzai && banzaiWon) || (!banzai && atlasWon)))
                        || (!teamRoom && hacks == mostHacks)) {
                    awardCredits += ExoProps.getCreditsWin(); // winning
                }
                int awardXP = awardCredits;

                switch (ExoGameData.getEvent()) {
                    case "halloween":
                        awardXP +=
                                player.getGrenadeHacks()
                                        * ExoProps.getCreditsPerHack(); // net double
                        awardXP *= 2;
                        break;
                    case "holiday":
                        awardXP +=
                                player.getGrenadeHacks()
                                        * ExoProps.getCreditsPerHack()
                                        * 3; // net quadruple
                        // adventure time
                        if (player.getSuit().Show.equals("4")) {
                            awardXP *= 4;
                        }
                        break;
                }

                awardXP *= ExoProps.getTotalXPMultiplier();
                awardCredits *= ExoProps.getTotalCreditsMultiplier();

                if (!tegID.equals("")) {
                    ExoPlayerDBUpdateOutput playerDBUpdate =
                            ExoDB.endOfMatchPlayerUpdate(
                                    tegID,
                                    new ExoPlayerDBUpdateInput(
                                            awardCredits,
                                            awardXP,
                                            user.getVariable("suitId").getIntValue()));

                    userSummary.putInt("level", playerDBUpdate.level);
                    userSummary.putInt("totalXP", playerDBUpdate.xp);
                    userSummary.putInt("totalCred", playerDBUpdate.credits);
                    userSummary.putInt("battleXP", awardXP);
                    userSummary.putInt("battleCred", awardCredits);
                    // TODO "Missions": fed into updateCompletedMissions
                    userSummary.putSFSObject("Missions", new SFSObject());
                } else {
                    userSummary.putInt("level", 1);
                    userSummary.putInt("totalXP", 0);
                    userSummary.putInt("totalCred", 0);
                    userSummary.putInt("battleXP", awardXP); // seen in videos as being non-zero
                    userSummary.putInt("battleCred", 0);
                    userSummary.putSFSObject("Missions", new SFSObject());
                }

                sendSummaryParams.putSFSObject(String.valueOf(user.getPlayerId(room)), userSummary);
            }
        }

        sendSummaryParams.putInt("BanzaiTotal", banzaiHacks.get());
        sendSummaryParams.putInt("AtlasTotal", atlasHacks.get());

        int mapId = (int) (Math.random() * ExoMapManager.getMapCount()) + 1;
        setVariables(
                List.of(
                        new SFSRoomVariable("mapId", mapId),
                        new SFSRoomVariable("lastMapLoadedId", mapId)));

        room.getExtension().send("sendSummary", sendSummaryParams, room.getPlayersList());

        queueTime = -10f;
    }

    @Override
    public float tick(ISFSArray eventQueue, Room room) {
        float deltaTime = super.tick(eventQueue, room);

        if (queueTime > 0f) {
            double oldQueueTime = Math.ceil(queueTime);
            queueTime = Math.max(queueTime - deltaTime, 0f);
            double ceiledQueueTime = Math.ceil(queueTime);

            if (queueTime == 0f) {
                setVariables(List.of(new SFSRoomVariable("state", "play")));

                world.prime();
                for (User user : room.getPlayersList()) {
                    ((ExoPlayer) user.getProperty("ExoPlayer")).prime();
                }

                if (world.map.scale != 0f) {
                    peek = new ExoPeek();
                    peekHandle =
                            scheduler.scheduleAtFixedRate(
                                    new Thread(peek, String.format("peek_%s", room.getName())),
                                    62500,
                                    125000,
                                    TimeUnit.NANOSECONDS);
                }

                ISFSObject timerUpdate = new SFSObject();
                timerUpdate.putInt("queueTime", 0);
                room.getExtension().send("queueTime", timerUpdate, room.getPlayersList());
            } else if (ceiledQueueTime < oldQueueTime) {
                ISFSObject timerUpdate = new SFSObject();
                timerUpdate.putInt("queueTime", (int) ceiledQueueTime);
                room.getExtension().send("queueTime", timerUpdate, room.getPlayersList());
            }
        } else if (!room.containsVariable("stop")) {
            double oldGameTime = Math.floor(gameTime);
            gameTime += deltaTime;
            double flooredGameTime = Math.floor(gameTime);

            if (flooredGameTime > oldGameTime) {
                setVariables(List.of(new SFSRoomVariable("time", (int) flooredGameTime)));
            }

            world.tick(eventQueue, room);

            if (flooredGameTime > (double) timeLimit) {
                stop("timeout");
            } else if (room.getPlayersList().size() < 2) {
                stop("playersleft");
            } else {
                int hackLimit = room.getVariable("hackLimit").getIntValue();
                boolean maxedCaptures =
                        teamRoom
                                && (banzaiHacks.get() >= hackLimit
                                        || atlasHacks.get() >= hackLimit);
                int remainingBanzai = 0;
                int remainingAtlas = 0;
                for (User user : room.getPlayersList()) {
                    if (teamRoom) {
                        if (user.getVariable("faction").getStringValue().equals("banzai")) {
                            remainingBanzai++;
                        } else {
                            remainingAtlas++;
                        }
                    } else {
                        if (((ExoPlayer) user.getProperty("ExoPlayer")).getHacks() >= hackLimit) {
                            maxedCaptures = true;
                            break;
                        }
                    }
                }
                if (maxedCaptures) {
                    stop("capturelimit");
                } else if (teamRoom) {
                    if (remainingBanzai == 0) {
                        stop("banzaileft");
                    } else if (remainingAtlas == 0) {
                        stop("atlasleft");
                    } else {
                        int imbalance = remainingBanzai - remainingAtlas;
                        if (imbalance > 1 || imbalance < -1) {
                            stop("teamimbalance");
                        }
                    }
                }
            }
        } else {
            queueTime += deltaTime;

            if (queueTime >= 0f) {
                init();
            } else if (queueTime >= -1f && !resetPlayerVars) {
                for (User u : room.getPlayersList()) {
                    ExoPlayer player = (ExoPlayer) u.getProperty("ExoPlayer");

                    List<UserVariable> userVars = new ArrayList<>(ExoEntryUtils.initialUserVars);
                    userVars.add(new SFSUserVariable("health", player.getSuit().Health));
                    player.setVariables(userVars);

                    player.reset();
                }
                resetPlayerVars = true;
            }
        }

        return deltaTime;
    }

    @Override
    public void run() {
        try {
            ISFSArray eventQueue = new SFSArray();
            tick(eventQueue, room);
            ExoSendUtils.sendEventArrayToAll(room, eventQueue);
        } catch (ExoRuntimeException e) {
            room.getExtension()
                    .handleInternalMessage(
                            "warnLog",
                            new ExoRuntimeException("room run sanitization exception", e));
        } catch (Exception e) {
            room.getExtension()
                    .handleInternalMessage(
                            "errorLog", new ExoRuntimeException("room run error", e));
        }
    }

    private void setVariables(List<RoomVariable> variables) {
        SmartFoxServer.getInstance()
                .getAPIManager()
                .getSFSApi()
                .setRoomVariables(null, room, variables);
    }

    public ExoWorld getWorld() {
        return world;
    }

    private class ExoPeek extends JPanel implements Runnable {
        public final JFrame frame = new JFrame("ExoPeek");
        public final Container canvas = frame.getContentPane();

        public ExoPeek() {
            setPreferredSize(new Dimension((int) world.map.size.x, (int) world.map.size.y));
            canvas.add(this);
            frame.pack();
            frame.setResizable(false);
            frame.setVisible(true);
            repaint();
        }

        @Override
        public void paintComponent(Graphics g) {
            super.paintComponent(g);
            world.draw(g);
        }

        @Override
        public void run() {
            try {
                repaint();
            } catch (ExoRuntimeException e) {
                room.getExtension()
                        .handleInternalMessage(
                                "warnLog",
                                new ExoRuntimeException("room evt sanitization exception", e));
            } catch (Exception e) {
                room.getExtension()
                        .handleInternalMessage(
                                "errorLog", new ExoRuntimeException("room evt error", e));
            }
        }
    }
}
