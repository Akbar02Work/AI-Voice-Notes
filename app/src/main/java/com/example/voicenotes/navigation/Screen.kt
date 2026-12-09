package com.example.voicenotes.navigation

/**
 * Маршруты навигации.
 */
sealed class Screen(val route: String) {
    object NotesList : Screen("notes_list")
    object NoteDetails : Screen("note_details/{noteId}?autoPlay={autoPlay}") {
        fun createRoute(noteId: Long, autoPlay: Boolean = false) = "note_details/$noteId?autoPlay=$autoPlay"
    }
    object Trash : Screen("trash")
    object Settings : Screen("settings")
}
