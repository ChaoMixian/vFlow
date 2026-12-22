package com.chaomixian.vflow.core.workflow

import android.content.Context
import com.chaomixian.vflow.data.storage.WorkflowListPrefs
import com.chaomixian.vflow.data.storage.jsonPrefsListStore
import com.chaomixian.vflow.core.workflow.model.WorkflowTile

class TileManager(val context: Context) {
    private val store = jsonPrefsListStore<WorkflowTile>(
        context.getSharedPreferences(WorkflowListPrefs.TILES_PREFERENCES, Context.MODE_PRIVATE),
        WorkflowListPrefs.TILE_LIST_KEY,
        "TileManager"
    )

    /**
     * 保存Tile分配
     */
    fun saveTile(tile: WorkflowTile) {
        store.update { tiles ->
            val index = tiles.indexOfFirst { it.tileIndex == tile.tileIndex }
            if (index != -1) {
                tiles[index] = tile
            } else {
                tiles.add(tile)
            }
        }
    }

    /**
     * 获取指定索引的Tile
     */
    fun getTile(tileIndex: Int): WorkflowTile? {
        return getAllTiles().find { it.tileIndex == tileIndex }
    }

    /**
     * 获取所有已分配的Tile
     */
    fun getAllTiles(): List<WorkflowTile> = store.read()

    /**
     * 获取所有20个Tile的列表（包括未分配的）
     */
    fun getAllTilesWithEmpty(): List<WorkflowTile> {
        val assignedTiles = getAllTiles()
        return (0 until WorkflowTile.TILE_COUNT).map { index ->
            assignedTiles.find { it.tileIndex == index } ?: WorkflowTile(index, null)
        }
    }

    /**
     * 移除Tile分配
     */
    fun removeTile(tileIndex: Int) {
        store.update { tiles ->
            tiles.removeAll { it.tileIndex == tileIndex }
        }
    }

    /**
     * 根据workflowId获取已分配的Tile
     */
    fun getTileByWorkflowId(workflowId: String): WorkflowTile? {
        return getAllTiles().find { it.workflowId == workflowId }
    }

    /**
     * 移除工作流的Tile分配
     */
    fun removeTileByWorkflowId(workflowId: String) {
        store.update { tiles ->
            tiles.removeAll { it.workflowId == workflowId }
        }
    }
}
