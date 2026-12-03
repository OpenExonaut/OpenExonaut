/*
 * SPDX-FileCopyrightText: 2022-2024 OpenATBP Contributors, 2024-2026 OpenExonaut Contributors
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

const bcrypt = require('bcrypt');
const dbOp = require('./db-operations.js');
const crypto = require('crypto');

const halloweenTempSuits = function (inventory, faction) {
  const suit = faction === '1' ? '4' : '38';
  if (!inventory.includes(suit)) inventory.push(suit);
  return inventory;
};

const holidayTempSuits = function (inventory, faction, gameData) {
  // adventure time
  // TODO: precalculate these arrays!
  const suits = gameData.suits.filter(
    (suit) =>
      suit.Show === '4' &&
      suit.Faction === faction &&
      !suit.Name.includes('Elite ')
  );
  for (var i in suits) {
    if (!inventory.includes(suits[i].ID)) inventory.push(suits[i].ID);
  }
  return inventory;
};

const eventTempSuits = function (inventory, faction, gameData, event) {
  switch (event) {
    case 'halloween':
      return halloweenTempSuits(inventory, faction);
    case 'holiday':
      return holidayTempSuits(inventory, faction, gameData);
    default:
      return inventory;
  }
};

module.exports = {
  handleRegister: function (username, password, names, forgot, collection) {
    return new Promise(function (resolve, reject) {
      bcrypt.hash(password, 10, (err, hash) => {
        var name = '';
        for (var i in names) {
          name += names[i];
          if (i != names.length - 1 && names[i] != '') name += ' ';
        }
        collection
          .findOne({
            $or: [
              { 'user.TEGid': { $regex: new RegExp(`^${username}$`, 'i') } },
              {
                'user.dname': name
                  .replace('[DEV] ', '')
                  .replace('[EXODEV] ', ''),
              },
            ],
          })
          .then((u) => {
            if (u != null) {
              resolve('login');
            } else {
              bcrypt.hash(forgot, 10, (er, has) => {
                dbOp
                  .createNewUser(username, name, hash, has, collection)
                  .then((u) => {
                    resolve(u);
                  })
                  .catch(console.error);
              });
            }
          })
          .catch(console.error);
      });
    });
  },
  handleForgotPassword: function (username, forgot, password, collection) {
    return new Promise(function (resolve, reject) {
      collection
        .findOne({ 'user.TEGid': { $regex: new RegExp(`^${username}$`, 'i') } })
        .then((u) => {
          if (u != null) {
            bcrypt.compare(forgot, u.forgot, (err, res) => {
              if (res) {
                bcrypt.hash(password, 10, (err, hash) => {
                  var today = new Date();
                  today.setDate(today.getDate() + 1);
                  var newSession = {
                    token: `${crypto.randomUUID()}`,
                    expires_at: today,
                    renewable: false,
                  };
                  var newAuthID = `${crypto.randomBytes(48).toString('base64url')}`;
                  collection
                    .updateOne(
                      {
                        'user.TEGid': {
                          $regex: new RegExp(`^${username}$`, 'i'),
                        },
                      },
                      {
                        $set: {
                          session: newSession,
                          'user.authid': newAuthID,
                          'user.authpass': hash,
                        },
                      }
                    )
                    .then((r) => {
                      u.session = newSession;
                      u.user.authid = newAuthID;
                      u.user.authpass = hash;
                      resolve(u);
                    })
                    .catch((e) => {
                      reject(e);
                    });
                });
              } else reject('No user found');
            });
          } else reject('Null');
        })
        .catch((e) => {
          console.log(e);
          reject();
        });
    });
  },
  handleEmail: function (
    TEGid,
    emailAddress,
    token,
    collection,
    mailObject,
    baseURL,
    transport
  ) {
    return new Promise(function (resolve, reject) {
      collection
        .findOne({
          'user.TEGid': TEGid,
          'session.token': token,
        })
        .then((u) => {
          if (u != null) {
            if (Date.now() < Date.parse(u.session.expires_at)) {
              var today = new Date();
              today.setDate(today.getDate() + 1);
              u.reset.token = `${crypto.randomBytes(48).toString('base64url')}`;
              collection
                .updateOne(
                  {
                    'user.TEGid': u.user.TEGid,
                  },
                  {
                    $set: {
                      email: {
                        address: emailAddress,
                        confirmed: false,
                      },
                      reset: {
                        token: u.reset.token,
                        expires_at: today,
                        renewable: false,
                      },
                    },
                  }
                )
                .then((d) => {
                  const link = `${baseURL}/confirm?TEGid=${u.user.TEGid}&token=${u.reset.token}`;
                  transport
                    .sendMail({
                      from: {
                        name: mailObject.name,
                        address: mailObject.address,
                      },
                      to: emailAddress,
                      subject: mailObject.confirm.subject(u.user.TEGid),
                      text: mailObject.confirm.text(u.user.TEGid, link),
                      html: mailObject.confirm.html(u.user.TEGid, link),
                    })
                    .then((info) => {
                      resolve(u);
                    })
                    .catch((err) => {
                      reject(err);
                    });
                })
                .catch((err) => {
                  reject(err);
                });
            } else reject('Session for email confirmation expired.');
          } else reject('User for email confirmation not found.');
        })
        .catch((err) => {
          reject(err);
        });
    });
  },
  handleUsernames: function (email, collection, mailObject, transport) {
    return new Promise(function (resolve, reject) {
      collection
        .find({
          'email.address': { $regex: new RegExp(`^${email}$`, 'i') },
        })
        .toArray()
        .then((userArray) => {
          if (userArray.length != 0) {
            const usernames = userArray.map((u) => {
              return u.user.TEGid;
            });
            transport
              .sendMail({
                from: {
                  name: mailObject.name,
                  address: mailObject.address,
                },
                to: email,
                subject: mailObject.usernames.subject(),
                text: mailObject.usernames.text(usernames),
                html: mailObject.usernames.html(usernames),
              })
              .then((info) => {
                resolve(info);
              })
              .catch((err) => {
                reject(err);
              });
          } else resolve(userArray);
        })
        .catch((err) => {
          reject(err);
        });
    });
  },
  handleRecovery: function (
    username,
    email,
    collection,
    mailObject,
    baseURL,
    transport
  ) {
    return new Promise(function (resolve, reject) {
      collection
        .findOne({
          'user.TEGid': { $regex: new RegExp(`^${username}$`, 'i') },
          'email.address': { $regex: new RegExp(`^${email}$`, 'i') },
        })
        .then((u) => {
          if (u != null) {
            var today = new Date();
            today.setDate(today.getDate() + 1);
            u.reset.token = `${crypto.randomBytes(48).toString('base64url')}`;
            collection
              .updateOne(
                {
                  'user.TEGid': u.user.TEGid,
                },
                {
                  $set: {
                    reset: {
                      token: u.reset.token,
                      expires_at: today,
                      renewable: false,
                    },
                  },
                }
              )
              .then((d) => {
                const link = `${baseURL}/reset?TEGid=${u.user.TEGid}&token=${u.reset.token}`;
                transport
                  .sendMail({
                    from: {
                      name: mailObject.name,
                      address: mailObject.address,
                    },
                    to: u.email.address,
                    subject: mailObject.recovery.subject(u.user.TEGid),
                    text: mailObject.recovery.text(u.user.TEGid, link),
                    html: mailObject.recovery.html(u.user.TEGid, link),
                  })
                  .then((info) => {
                    resolve(u);
                  })
                  .catch((err) => {
                    reject(err);
                  });
              })
              .catch((e) => {
                reject(e);
              });
          } else resolve(u);
        })
        .catch((err) => {
          reject(err);
        });
    });
  },
  handleReset: function (TEGid, token, forgot, password, collection) {
    return new Promise(function (resolve, reject) {
      collection
        .findOne({
          'user.TEGid': TEGid,
          'reset.token': token,
        })
        .then((u) => {
          if (u != null) {
            if (Date.now() < Date.parse(u.reset.expires_at)) {
              bcrypt.hash(password, 10, (err, passwordHash) => {
                bcrypt.hash(forgot, 10, (er, forgotHash) => {
                  const expireNow = new Date();
                  collection
                    .updateOne(
                      {
                        'user.TEGid': u.user.TEGid,
                      },
                      {
                        $set: {
                          'reset.expires_at': expireNow,
                          'session.expires_at': expireNow,
                          forgot: forgotHash,
                          'user.authpass': passwordHash,
                        },
                      }
                    )
                    .then((d) => {
                      resolve(u);
                    })
                    .catch((e) => {
                      reject(e);
                    });
                });
              });
            } else reject('Session for account reset expired.');
          } else reject('User for reset not found.');
        })
        .catch((e) => {
          reject(e);
        });
    });
  },

  handleLogin: function (TEGid, authid, collection, event) {
    // /exonaut/ExonautPlayerAuthenticate PROVIDES TEGid, authid RETURNS a lot
    return new Promise(function (resolve, reject) {
      collection
        .findOne({
          'user.TEGid': `${TEGid}`,
          'user.authid': `${authid}`,
        })
        .then((u) => {
          if (u != null) {
            //User exists
            if (u.player.Faction == 0) {
              //User has not yet joined a faction
              resolve({
                status: 'newplayer',
                player: {
                  TEGID: `${u.user.TEGid}`,
                  LoginName: `${u.user.authid}`,
                },
              });
            } else {
              resolve({
                status: 'exoplayer',
                player: {
                  TEGID: `${u.user.TEGid}`,
                  LoginName: `${u.user.authid}`,
                  ID: `${Number('0x' + u.session.token.split('-')[0].slice(0, -1))}`,
                  Faction: `${u.player.Faction}`,
                  Level: `${u.player.Level}`,
                  XP: `${u.player.XP}`,
                  Credits: `${u.player.Credits}`,
                  SessionID: `${u.session.token}`,
                  LastSuit: `${u.player.LastSuit}`,
                },
                suitsOwned: eventTempSuits(
                  u.inventory,
                  u.player.Faction,
                  event
                ),
                missionsCompleted: [], // TODO
                missionsProgress: [], // TODO
              });
            }
          } else {
            //User does not exist
            resolve({ status: 'guest' });
          }
        })
        .catch((err) => {
          reject(err);
        });
    });
  },
  handleInstall: function (
    TEGid,
    login,
    suitToEquip,
    faction,
    collection,
    gameData,
    event
  ) {
    // /exonaut/ExonautPlayerInstall PROVIDES TEGid, login, dname, suit, faction RETURNS a lot
    return new Promise(function (resolve, reject) {
      try {
        const foundSuit = gameData.suits.find(
          (suit) => suit.ID === suitToEquip
        );
        if (foundSuit.Guest == '1') {
          if (foundSuit.Faction == faction) {
            collection
              .findOneAndUpdate(
                {
                  'user.TEGid': TEGid,
                  'user.authid': login,
                  'player.Faction': 0,
                },
                {
                  $push: { inventory: suitToEquip },
                  $set: {
                    'player.LastSuit': suitToEquip,
                    'player.Faction': faction,
                  },
                },
                { returnDocument: 'after' }
              )
              .then((u) => {
                if (u != null) {
                  resolve({
                    status: 'new',
                    id: `${Number('0x' + u.session.token.split('-')[0].slice(0, -1))}`,
                    suitsOwned: eventTempSuits(
                      u.inventory,
                      u.player.Faction,
                      event
                    ),
                    missionsCompleted: [], // TODO
                    missionsProgress: [], // TODO
                  });
                } else {
                  reject(new Error('null user from faction registration.'));
                }
              });
          } else {
            reject(new Error('Suit does not belong to faction'));
          }
        } else {
          reject(new Error('Not a starting suit'));
        }
      } catch (err) {
        reject(err);
      }
    });
  },
  handlePurchase: function (TEGid, exId, suitToPurchase, collection, gameData) {
    // /exonaut/ExonautPlayerBuySuit PROVIDES TEGid, exId, buySuitId, toCharge=1 RETURNS result
    return new Promise(function (resolve, reject) {
      try {
        const foundSuit = gameData.suits.find(
          (suit) => suit.ID === suitToPurchase
        );
        if (foundSuit) {
          const exIdRegex = new RegExp(
            `^${Number(exId).toString(16).padStart(7, '0')}`,
            'i'
          );
          collection
            .updateOne(
              {
                // matching against the user
                'user.TEGid': TEGid,
                'session.token': { $regex: exIdRegex },

                // ensuring user has enough credits...
                'player.Credits': { $gte: Number(foundSuit.Cost) },
                // ... and does not already have the suit
                inventory: { $ne: suitToPurchase },
              },
              {
                // both subtract the credits and add the suit
                $inc: { 'player.Credits': foundSuit.Cost * -1 },
                $push: { inventory: suitToPurchase },
              }
            )
            .then((r) => {
              if (r.modifiedCount == 0) {
                resolve({ status: 'fail' });
              } else {
                resolve({ status: 'success' });
              }
            });
        } else {
          reject(new Error('Suit not found'));
        }
      } catch (err) {
        reject(err);
      }
    });
  },
  // TODO
  handleMetric: function () {
    // /exonaut/ExonautMetric PROVIDES SessionID, ID, WantToPlay, GuestOrLogin, InHangar, RequestBattle, RequestTeamBattle, InLobby, MatchReady, NewMatchStart, DropIntoMatch, MatchLeftQuit, MatchLeftError, MatchCompleted, sessionTime RETURNS result
    return new Promise(function (resolve, reject) {
      resolve({});
    });
  },
  // TODO
  handleMissionProgress: function (exId) {
    // /exonaut/ExonautPlayerGetMissionProgress PROVIDES exId RETURNS result
    return new Promise(function (resolve, reject) {
      resolve({ status: 'fail' }); // client tolerates "fail"
    });
  },
};
