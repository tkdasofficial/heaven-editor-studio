package com.heaven.editor.studio.android.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "projects",
    indices = [
        Index(value = ["isArchived", "modifiedAt"], name = "idx_projects_archived_modified"),
        Index(value = ["name"], name = "idx_projects_name"),
        Index(value = ["recoveryTimestamp"], name = "idx_projects_recovery")
    ]
)
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val typeName: String,
    val createdAt: Long,
    val modifiedAt: Long,
    val lastOpenedAt: Long,
    val isArchived: Boolean = false,
    val summaryDims: String = "",
    val itemCount: Int = 0,
    val documentJson: String,
    val recoveryJson: String? = null,
    val recoveryTimestamp: Long? = null
)
