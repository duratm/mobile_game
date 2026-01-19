# Multiplayer Game API Specification v2.0
## Server-Authoritative Architecture

## Overview

This document specifies a **server-authoritative** multiplayer architecture where:
- **Server** is the single source of truth for all game state
- **Server** handles map generation, enemy AI, collision detection, and scoring
- **Clients** only send inputs and render the state received from server
- **Maximum synchronization** - all players see the exact same game state

---

## Architecture Principles

### Client Responsibilities
1. Send player inputs (movement direction, ability activation)
2. Render game state received from server
3. Handle local UI and audio
4. Interpolate between server updates for smooth visuals

### Server Responsibilities
1. Generate and manage the map
2. Process player inputs and calculate positions
3. Run enemy AI and pathfinding
4. Detect all collisions (player-wall, player-enemy, projectile-enemy)
5. Manage game events (damage, scoring, death, respawn)
6. Broadcast authoritative game state to all clients

---

## Table of Contents

1. [Data Models](#data-models)
2. [REST API Endpoints](#rest-api-endpoints)
3. [WebSocket API](#websocket-api)
4. [Server Game Loop](#server-game-loop)
5. [Implementation Guide](#implementation-guide)

---

## Data Models

### MapCell

```json
{
  "x": "integer",
  "y": "integer",
  "type": "integer (0=empty, 1=wall, 2=portal, 3=coin, 4=red_portal)"
}
```

### Coordinate System

**IMPORTANT:** All positions use cell-based coordinates:
- Origin (0, 0) is at the **top-left** corner of the map
- X increases to the right (column index)
- Y increases downward (row index)
- Position values are in **cell units** (e.g., position 20.5, 15.3 means between cells)

For a 40x40 map:
- Top-left corner: (0, 0)
- Center: (20, 20)
- Bottom-right corner: (39, 39)

The client converts these to its internal world coordinate system for rendering:
```
worldX = (positionX - mapWidth/2 + 0.5) * cellSize
worldY = (mapHeight/2 - positionY - 0.5) * cellSize
```

### MapState

Server-generated map that all clients render.

```json
{
  "width": 40,
  "height": 40,
  "seed": "long (for reference)",
  "cells": "MapCell[]",
  "spawnPoints": [
    {"x": 20, "y": 20},
    {"x": 5, "y": 5},
    {"x": 35, "y": 35},
    {"x": 5, "y": 35}
  ]
}
```

### EnemyState

Server-controlled enemy.

```json
{
  "id": "string",
  "positionX": "float",
  "positionY": "float",
  "rotation": "float",
  "health": "float",
  "maxHealth": "float",
  "isActive": "boolean",
  "isBoss": "boolean",
  "targetPlayerId": "string | null"
}
```

### ProjectileState

Server-controlled projectile.

```json
{
  "id": "string",
  "ownerId": "string (player who fired)",
  "positionX": "float",
  "positionY": "float",
  "velocityX": "float",
  "velocityY": "float",
  "isActive": "boolean"
}
```

### PlayerState (Server-Authoritative)

```json
{
  "playerId": "string",
  "positionX": "float",
  "positionY": "float",
  "rotation": "float",
  "velocityX": "float",
  "velocityY": "float",
  "health": "integer",
  "maxHealth": "integer",
  "score": "integer",
  "coins": "integer",
  "isAlive": "boolean",
  "activeUpgradeId": "integer (0=none, 1=drill, 2=gun)",
  "isAbilityActive": "boolean",
  "abilityCooldown": "float (seconds remaining)",
  "skinId": "integer",
  "colorR": "float",
  "colorG": "float",
  "colorB": "float",
  "colorA": "float"
}
```

### GameState (Full Authoritative State)

Broadcast from server to all clients.

```json
{
  "roomId": "string",
  "timestamp": "long",
  "tick": "integer (server tick number)",
  "gameTime": "float (seconds elapsed)",
  "timeRemaining": "float (seconds)",
  "status": "PLAYING | PAUSED | FINISHED",
  "map": "MapState (only sent once at game start)",
  "mapChanges": "MapCell[] (delta updates)",
  "players": "PlayerState[]",
  "enemies": "EnemyState[]",
  "projectiles": "ProjectileState[]",
  "events": "GameEvent[]"
}
```

### PlayerInput (Client → Server)

The ONLY thing clients send during gameplay.

```json
{
  "type": "player_input",
  "roomId": "string",
  "playerId": "string",
  "inputX": "float (-1.0 to 1.0, joystick X)",
  "inputY": "float (-1.0 to 1.0, joystick Y)",
  "abilityPressed": "boolean",
  "sequenceNumber": "integer (for reconciliation)",
  "timestamp": "long"
}
```

### GameEvent

Server-generated events.

```json
{
  "id": "string",
  "type": "string",
  "tick": "integer",
  "data": "object"
}
```

**Event Types:**
- `PLAYER_DAMAGED` - `{playerId, damage, sourceType, sourceId}`
- `PLAYER_DIED` - `{playerId, killerId}`
- `PLAYER_RESPAWNED` - `{playerId, spawnX, spawnY}`
- `PLAYER_SCORED` - `{playerId, points, reason}`
- `COIN_COLLECTED` - `{playerId, coinX, coinY, value}`
- `ENEMY_DAMAGED` - `{enemyId, damage, playerId}`
- `ENEMY_KILLED` - `{enemyId, killerId, points}`
- `ENEMY_SPAWNED` - `{enemyId, x, y, isBoss}`
- `WALL_DESTROYED` - `{x, y, playerId}`
- `PROJECTILE_FIRED` - `{projectileId, playerId, x, y, vx, vy}`
- `PORTAL_USED` - `{playerId, fromX, fromY, toX, toY}`
- `GAME_OVER` - `{winnerId, scores}`

### RoomSettings

```json
{
  "isPrivate": "boolean",
  "password": "string | null",
  "timeLimit": "integer (seconds)",
  "scoreLimit": "integer",
  "mapWidth": "integer (default: 40)",
  "mapHeight": "integer (default: 40)",
  "enemyCount": "integer (default: 5)",
  "coinCount": "integer (default: 20)",
  "enableBoss": "boolean",
  "tickRate": "integer (default: 20, server updates per second)"
}
```

---

## REST API Endpoints

### Authentication

Same as v1 - no changes.

#### POST `/api/auth/google`
#### POST `/api/auth/guest`

---

### Room Management

#### POST `/api/rooms`

Create a new game room. Server generates the map.

**Request:**
```json
{
  "name": "string",
  "maxPlayers": 4,
  "gameMode": "FREE_FOR_ALL",
  "settings": {
    "timeLimit": 300,
    "scoreLimit": 100,
    "mapWidth": 40,
    "mapHeight": 40,
    "enemyCount": 5,
    "coinCount": 20,
    "enableBoss": false,
    "tickRate": 20
  }
}
```

**Response:**
```json
{
  "id": "room_uuid",
  "name": "Room Name",
  "hostId": "player_uuid",
  "players": [],
  "maxPlayers": 4,
  "status": "WAITING",
  "gameMode": "FREE_FOR_ALL",
  "settings": {
    "mapWidth": 40,
    "mapHeight": 40,
    "enemyCount": 5,
    "tickRate": 20
  }
}
```

> ⚠️ **Note:** Map is NOT included in room response. Map is sent via WebSocket when game starts.

---

#### Other Room Endpoints

Same as v1:
- `GET /api/rooms`
- `POST /api/rooms/{roomId}/join`
- `POST /api/rooms/{roomId}/leave`
- `POST /api/rooms/{roomId}/ready`
- `POST /api/rooms/{roomId}/start`

---

## WebSocket API

### Connection

**URL:** `ws://<server>/ws?token=<jwt_token>`

---

### Client → Server Messages

#### join_room
```json
{
  "type": "join_room",
  "roomId": "string",
  "player": {
    "id": "string",
    "displayName": "string",
    "skinId": 0,
    "upgradeId": 0
  }
}
```

#### leave_room
```json
{
  "type": "leave_room",
  "roomId": "string",
  "playerId": "string"
}
```

#### player_ready
```json
{
  "type": "player_ready",
  "roomId": "string",
  "playerId": "string",
  "isReady": true
}
```

#### player_input ⚡ (High Frequency ~20-60Hz)

**This is the ONLY message clients send during gameplay.**

```json
{
  "type": "player_input",
  "roomId": "string",
  "playerId": "string",
  "inputX": 0.5,
  "inputY": -0.3,
  "abilityPressed": true,
  "sequenceNumber": 12345,
  "timestamp": 1234567890123
}
```

| Field | Type | Description |
|-------|------|-------------|
| `inputX` | float | Joystick X axis (-1.0 to 1.0) |
| `inputY` | float | Joystick Y axis (-1.0 to 1.0) |
| `abilityPressed` | boolean | Is ability button pressed |
| `sequenceNumber` | integer | For client-side prediction reconciliation |
| `timestamp` | long | Client timestamp |

#### chat
```json
{
  "type": "chat",
  "roomId": "string",
  "playerId": "string",
  "playerName": "string",
  "message": "string",
  "timestamp": 1234567890123
}
```

---

### Server → Client Messages

#### room_update
Same as v1.

#### player_joined
Same as v1.

#### player_left
Same as v1.

#### player_ready_changed
Same as v1.

#### game_started

Sent when host starts the game. **Includes the full map.**

```json
{
  "type": "game_started",
  "roomId": "string",
  "initialState": {
    "roomId": "string",
    "timestamp": 1234567890123,
    "tick": 0,
    "gameTime": 0.0,
    "timeRemaining": 300.0,
    "status": "PLAYING",
    "map": {
      "width": 40,
      "height": 40,
      "seed": 123456789,
      "cells": [
        {"x": 0, "y": 0, "type": 1},
        {"x": 1, "y": 0, "type": 1},
        ...
      ],
      "spawnPoints": [
        {"x": 20, "y": 20},
        {"x": 5, "y": 5}
      ]
    },
    "players": [
      {
        "playerId": "player1",
        "positionX": 20.5,
        "positionY": 20.5,
        "rotation": 0,
        "health": 100,
        "score": 0,
        "isAlive": true,
        "colorR": 1.0,
        "colorG": 0.0,
        "colorB": 0.0,
        "colorA": 1.0
      }
    ],
    "enemies": [
      {
        "id": "enemy1",
        "positionX": 10.0,
        "positionY": 10.0,
        "health": 1.0,
        "isActive": true,
        "isBoss": false
      }
    ],
    "projectiles": [],
    "events": []
  }
}
```

#### game_state_update ⚡ (High Frequency ~20Hz)

**The main synchronization message. Contains FULL authoritative state.**

```json
{
  "type": "game_state_update",
  "state": {
    "roomId": "string",
    "timestamp": 1234567890123,
    "tick": 100,
    "gameTime": 5.0,
    "timeRemaining": 295.0,
    "status": "PLAYING",
    "mapChanges": [
      {"x": 15, "y": 20, "type": 0}
    ],
    "players": [
      {
        "playerId": "player1",
        "positionX": 22.3,
        "positionY": 18.7,
        "rotation": 1.57,
        "velocityX": 0.1,
        "velocityY": 0.05,
        "health": 100,
        "score": 150,
        "coins": 5,
        "isAlive": true,
        "activeUpgradeId": 2,
        "isAbilityActive": true,
        "abilityCooldown": 0.0,
        "colorR": 1.0,
        "colorG": 0.0,
        "colorB": 0.0,
        "colorA": 1.0
      },
      {
        "playerId": "player2",
        "positionX": 10.0,
        "positionY": 15.0,
        "rotation": 3.14,
        "health": 80,
        "score": 100,
        "isAlive": true
      }
    ],
    "enemies": [
      {
        "id": "enemy1",
        "positionX": 12.5,
        "positionY": 12.5,
        "rotation": 0.5,
        "health": 0.5,
        "isActive": true,
        "isBoss": false,
        "targetPlayerId": "player1"
      }
    ],
    "projectiles": [
      {
        "id": "proj1",
        "ownerId": "player1",
        "positionX": 23.0,
        "positionY": 18.5,
        "velocityX": 5.0,
        "velocityY": 0.0,
        "isActive": true
      }
    ],
    "events": [
      {
        "id": "evt1",
        "type": "ENEMY_DAMAGED",
        "tick": 99,
        "data": {
          "enemyId": "enemy1",
          "damage": 0.5,
          "playerId": "player1"
        }
      }
    ]
  }
}
```

#### game_event

Individual event notification (for important events).

```json
{
  "type": "game_event",
  "event": {
    "id": "evt1",
    "type": "PLAYER_DIED",
    "tick": 150,
    "data": {
      "playerId": "player2",
      "killerId": "enemy1"
    }
  }
}
```

#### game_over

```json
{
  "type": "game_over",
  "roomId": "string",
  "winnerId": "player1",
  "finalScores": [
    {"playerId": "player1", "score": 500, "kills": 10, "deaths": 2},
    {"playerId": "player2", "score": 350, "kills": 7, "deaths": 5}
  ],
  "duration": 180.5
}
```

---

## Server Game Loop

The server runs an authoritative game loop:

```rust
// Pseudo-code for server game loop

const TICK_RATE: u32 = 20; // 20 updates per second
const TICK_DURATION: Duration = Duration::from_millis(1000 / TICK_RATE);

async fn game_loop(room: &mut GameRoom) {
    let mut tick: u64 = 0;
    let mut interval = tokio::time::interval(TICK_DURATION);
    
    // Generate map at game start
    let map = generate_map(room.settings.map_width, room.settings.map_height);
    let mut game_state = GameState::new(room, map);
    
    // Spawn players at spawn points
    for (i, player) in room.players.iter().enumerate() {
        let spawn = map.spawn_points[i % map.spawn_points.len()];
        game_state.spawn_player(player.id, spawn.x, spawn.y);
    }
    
    // Spawn enemies
    spawn_enemies(&mut game_state, room.settings.enemy_count);
    
    // Send initial state with full map
    room.broadcast(GameStartedMessage {
        initial_state: game_state.clone()
    }).await;
    
    // Main game loop
    loop {
        interval.tick().await;
        tick += 1;
        
        // 1. Process all pending player inputs
        for input in room.consume_pending_inputs() {
            process_player_input(&mut game_state, input);
        }
        
        // 2. Update player positions (with collision detection)
        for player in &mut game_state.players {
            update_player_physics(&mut player, &game_state.map, TICK_DURATION);
        }
        
        // 3. Process abilities (drilling, shooting)
        process_abilities(&mut game_state);
        
        // 4. Update enemy AI
        for enemy in &mut game_state.enemies {
            update_enemy_ai(&mut enemy, &game_state.players, &game_state.map);
        }
        
        // 5. Update projectiles
        update_projectiles(&mut game_state);
        
        // 6. Detect collisions
        detect_collisions(&mut game_state);
        
        // 7. Process game events (damage, scoring, etc.)
        process_events(&mut game_state);
        
        // 8. Check win conditions
        if check_game_over(&game_state) {
            room.broadcast(GameOverMessage { ... }).await;
            break;
        }
        
        // 9. Broadcast state to all players
        game_state.tick = tick;
        game_state.timestamp = current_time_millis();
        room.broadcast(GameStateUpdateMessage {
            state: game_state.to_delta() // Only send changes
        }).await;
        
        // Clear events after broadcasting
        game_state.events.clear();
    }
}

fn process_player_input(state: &mut GameState, input: PlayerInput) {
    if let Some(player) = state.get_player_mut(&input.player_id) {
        // Calculate desired velocity from input
        let speed = 3.0; // units per second
        player.velocity_x = input.input_x * speed;
        player.velocity_y = input.input_y * speed;
        
        // Update rotation based on movement direction
        if input.input_x.abs() > 0.1 || input.input_y.abs() > 0.1 {
            player.rotation = input.input_y.atan2(input.input_x);
        }
        
        // Handle ability
        player.ability_pressed = input.ability_pressed;
    }
}

fn update_player_physics(player: &mut PlayerState, map: &MapState, dt: Duration) {
    let dt_secs = dt.as_secs_f32();
    
    // Calculate new position
    let new_x = player.position_x + player.velocity_x * dt_secs;
    let new_y = player.position_y + player.velocity_y * dt_secs;
    
    // Check collision with walls
    if !is_colliding(new_x, player.position_y, map) {
        player.position_x = new_x;
    }
    if !is_colliding(player.position_x, new_y, map) {
        player.position_y = new_y;
    }
    
    // Check portals
    if let Some(portal) = check_portal(player.position_x, player.position_y, map) {
        // Teleport player
        player.position_x = portal.dest_x;
        player.position_y = portal.dest_y;
    }
    
    // Check coin collection
    if let Some(coin) = check_coin_collision(player.position_x, player.position_y, map) {
        player.coins += 1;
        player.score += 10;
        map.remove_coin(coin.x, coin.y);
        // Add event
    }
}

fn update_enemy_ai(enemy: &mut EnemyState, players: &[PlayerState], map: &MapState) {
    // Find nearest player
    let target = find_nearest_player(enemy, players);
    enemy.target_player_id = target.map(|p| p.player_id.clone());
    
    if let Some(target) = target {
        // Move towards player
        let dx = target.position_x - enemy.position_x;
        let dy = target.position_y - enemy.position_y;
        let dist = (dx*dx + dy*dy).sqrt();
        
        if dist > 0.1 {
            let speed = if enemy.is_boss { 1.5 } else { 2.0 };
            let vx = (dx / dist) * speed * DT;
            let vy = (dy / dist) * speed * DT;
            
            // Move with collision
            if !is_colliding(enemy.position_x + vx, enemy.position_y, map) {
                enemy.position_x += vx;
            }
            if !is_colliding(enemy.position_x, enemy.position_y + vy, map) {
                enemy.position_y += vy;
            }
            
            enemy.rotation = dy.atan2(dx);
        }
        
        // Check if touching player
        if dist < ENEMY_HIT_RADIUS {
            // Damage player (add event)
        }
    }
}

fn detect_collisions(state: &mut GameState) {
    // Projectile vs Enemy
    for projectile in &mut state.projectiles {
        if !projectile.is_active { continue; }
        
        for enemy in &mut state.enemies {
            if !enemy.is_active { continue; }
            
            let dx = projectile.position_x - enemy.position_x;
            let dy = projectile.position_y - enemy.position_y;
            let dist = (dx*dx + dy*dy).sqrt();
            
            if dist < PROJECTILE_HIT_RADIUS {
                // Hit!
                enemy.health -= 0.5;
                projectile.is_active = false;
                
                state.events.push(GameEvent {
                    type: "ENEMY_DAMAGED",
                    data: { enemy_id, damage, player_id: projectile.owner_id }
                });
                
                if enemy.health <= 0.0 {
                    enemy.is_active = false;
                    // Award points to shooter
                    if let Some(player) = state.get_player_mut(&projectile.owner_id) {
                        player.score += if enemy.is_boss { 100 } else { 25 };
                    }
                    state.events.push(GameEvent {
                        type: "ENEMY_KILLED",
                        data: { enemy_id, killer_id: projectile.owner_id }
                    });
                }
            }
        }
    }
    
    // Projectile vs Wall
    for projectile in &mut state.projectiles {
        if is_colliding(projectile.position_x, projectile.position_y, &state.map) {
            projectile.is_active = false;
        }
    }
    
    // Enemy vs Player
    for enemy in &state.enemies {
        if !enemy.is_active { continue; }
        
        for player in &mut state.players {
            if !player.is_alive { continue; }
            
            let dx = enemy.position_x - player.position_x;
            let dy = enemy.position_y - player.position_y;
            let dist = (dx*dx + dy*dy).sqrt();
            
            if dist < ENEMY_PLAYER_HIT_RADIUS {
                // Damage player
                let damage = if enemy.is_boss { 20 } else { 10 };
                player.health -= damage;
                
                // Knockback
                player.position_x -= (dx / dist) * KNOCKBACK_FORCE;
                player.position_y -= (dy / dist) * KNOCKBACK_FORCE;
                
                state.events.push(GameEvent {
                    type: "PLAYER_DAMAGED",
                    data: { player_id, damage, source_type: "enemy", source_id: enemy.id }
                });
                
                if player.health <= 0 {
                    player.is_alive = false;
                    state.events.push(GameEvent {
                        type: "PLAYER_DIED",
                        data: { player_id, killer_id: enemy.id }
                    });
                }
            }
        }
    }
}
```

---

## Client Implementation Guide

### Kotlin/Android Changes

The client should be modified to:

1. **Only send inputs, not positions**
2. **Render state received from server**
3. **Use interpolation for smooth visuals**

```kotlin
// MultiplayerViewModel changes

// Instead of sending position, send raw input
private fun startInputSending() {
    inputJob = viewModelScope.launch {
        while (isActive && isInGame) {
            val roomId = currentRoom?.id ?: continue
            
            // Get raw joystick input from native
            val input = MultiplayerBridge.getJoystickInput()
            val abilityPressed = MultiplayerBridge.isAbilityPressed()
            
            // Send only input, NOT position
            webSocket?.sendPlayerInput(
                roomId = roomId,
                playerId = localPlayerId,
                inputX = input.x,  // -1.0 to 1.0
                inputY = input.y,  // -1.0 to 1.0
                abilityPressed = abilityPressed,
                sequenceNumber = sequenceNumber++,
                timestamp = System.currentTimeMillis()
            )
            
            delay(INPUT_SEND_RATE_MS)
        }
    }
}

// Sync ALL state from server
private fun syncGameStateFromServer(state: GameState) {
    // Update map if changed
    state.mapChanges?.forEach { cell ->
        MultiplayerBridge.setMapCell(cell.x, cell.y, cell.type)
    }
    
    // Update local player position from server (authoritative)
    state.players.find { it.playerId == localPlayerId }?.let { localPlayer ->
        MultiplayerBridge.setLocalPlayerState(
            localPlayer.positionX,
            localPlayer.positionY,
            localPlayer.rotation,
            localPlayer.health,
            localPlayer.score,
            localPlayer.coins,
            localPlayer.isAlive,
            localPlayer.abilityCooldown
        )
    }
    
    // Update other players
    val others = state.players.filter { it.playerId != localPlayerId }
    MultiplayerBridge.syncRemotePlayers(others)
    
    // Update enemies
    MultiplayerBridge.syncEnemies(state.enemies)
    
    // Update projectiles
    MultiplayerBridge.syncProjectiles(state.projectiles)
    
    // Process events for sound/visual effects
    state.events.forEach { event ->
        handleGameEvent(event)
    }
}
```

### Native C++ Changes

```cpp
// Renderer should NOT calculate physics in multiplayer
// Instead, just render what the server tells us

void Renderer::updateMultiplayer() {
    if (!MultiplayerState::getInstance().isInGame()) {
        return;
    }
    
    // Get authoritative local player state from server
    auto localState = MultiplayerState::getInstance().getLocalPlayerState();
    circlePosition_.x = localState.positionX;
    circlePosition_.y = localState.positionY;
    playerRotation_ = localState.rotation;
    
    // Update map from server
    auto mapChanges = MultiplayerState::getInstance().getMapChanges();
    for (const auto& cell : mapChanges) {
        setMapCell(cell.x, cell.y, cell.type);
    }
    
    // Enemies are rendered from server state
    // Projectiles are rendered from server state
    // NO local physics calculation
}

void Renderer::render() {
    // ... existing render code ...
    
    if (MultiplayerState::getInstance().isInGame()) {
        // In multiplayer, use server state
        updateMultiplayer();
        
        // Render enemies from server
        auto enemies = MultiplayerState::getInstance().getEnemies();
        for (const auto& enemy : enemies) {
            if (enemy.isActive) {
                renderEnemy(enemy);
            }
        }
        
        // Render projectiles from server
        auto projectiles = MultiplayerState::getInstance().getProjectiles();
        for (const auto& proj : projectiles) {
            if (proj.isActive) {
                renderProjectile(proj);
            }
        }
        
        // Render remote players
        auto remotePlayers = MultiplayerState::getInstance().getRemotePlayers();
        for (const auto& player : remotePlayers) {
            if (player.isAlive) {
                renderRemotePlayer(player);
            }
        }
    } else {
        // Single player - use local physics
        updatePhysics();
        updateEnemies();
        // ... existing single player code ...
    }
}
```

---

## New Data Structures for Native

```cpp
// Add to Multiplayer.h

struct ServerPlayerState {
    float positionX;
    float positionY;
    float rotation;
    float velocityX;
    float velocityY;
    int health;
    int maxHealth;
    int score;
    int coins;
    bool isAlive;
    int activeUpgradeId;
    bool isAbilityActive;
    float abilityCooldown;
};

struct ServerEnemyState {
    std::string id;
    float positionX;
    float positionY;
    float rotation;
    float health;
    float maxHealth;
    bool isActive;
    bool isBoss;
};

struct ServerProjectileState {
    std::string id;
    std::string ownerId;
    float positionX;
    float positionY;
    float velocityX;
    float velocityY;
    bool isActive;
};

struct MapChange {
    int x;
    int y;
    int type;
};

class MultiplayerState {
    // ... existing code ...
    
    // Server-authoritative state
    ServerPlayerState localPlayerState_;
    std::vector<ServerEnemyState> enemies_;
    std::vector<ServerProjectileState> projectiles_;
    std::vector<MapChange> mapChanges_;
    
public:
    void setLocalPlayerState(const ServerPlayerState& state);
    ServerPlayerState getLocalPlayerState() const;
    
    void setEnemies(const std::vector<ServerEnemyState>& enemies);
    std::vector<ServerEnemyState> getEnemies() const;
    
    void setProjectiles(const std::vector<ServerProjectileState>& projectiles);
    std::vector<ServerProjectileState> getProjectiles() const;
    
    void addMapChange(int x, int y, int type);
    std::vector<MapChange> consumeMapChanges();
    
    // Joystick input (to send to server)
    void setJoystickInput(float x, float y);
    std::pair<float, float> getJoystickInput() const;
    
    void setAbilityPressed(bool pressed);
    bool isAbilityPressed() const;
};
```

---

## Summary of Changes from v1

| Aspect | v1 (Client-Authoritative) | v2 (Server-Authoritative) |
|--------|---------------------------|---------------------------|
| Player Position | Client calculates, sends to server | Server calculates from input |
| Collision Detection | Client-side | Server-side |
| Enemy AI | Client-side | Server-side |
| Map State | Seed-based sync | Server sends full map |
| Projectiles | Client-side | Server-side |
| Scoring | Client reports | Server calculates |
| Input Message | Position + rotation | Raw joystick values |
| State Update | Player positions only | Full game state |

---

## Testing Checklist

### Server
- [ ] Map generation works correctly
- [ ] Player spawn points are valid
- [ ] Player movement with collision
- [ ] Enemy AI pathfinding
- [ ] Projectile physics
- [ ] Collision detection (all types)
- [ ] Scoring system
- [ ] Event generation
- [ ] State broadcasting at tick rate
- [ ] Game over detection

### Client
- [ ] Receives and renders initial map
- [ ] Sends only input (not position)
- [ ] Renders player at server position
- [ ] Renders enemies from server
- [ ] Renders projectiles from server
- [ ] Handles map changes (wall destruction)
- [ ] Plays sounds/effects from events
- [ ] Interpolation for smooth visuals

---

## Rust Cargo Dependencies

```toml
[dependencies]
actix-web = "4"
actix-ws = "0.2"
tokio = { version = "1", features = ["full", "time"] }
serde = { version = "1", features = ["derive"] }
serde_json = "1"
jsonwebtoken = "9"
uuid = { version = "1", features = ["v4"] }
rand = "0.8"
chrono = "0.4"
dashmap = "5"
parking_lot = "0.12"
```

---

## Version History

| Version | Date | Changes |
|---------|------|---------|
| 1.0 | 2024-01-15 | Initial client-authoritative spec |
| 2.0 | 2024-01-15 | Server-authoritative architecture |

