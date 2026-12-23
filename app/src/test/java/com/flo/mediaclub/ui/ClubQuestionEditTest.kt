package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubProposal
import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.ProposalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClubQuestionEditTest {
    @Test
    fun `custom question delete label follows effective permission`() {
        assertNull(
            questionDeleteLabel(ActionPermission.OFF, isOwner = false, questionDefault = false),
        )
        assertEquals(
            "Propose delete",
            questionDeleteLabel(ActionPermission.PROPOSE, isOwner = false, questionDefault = false),
        )
        assertEquals(
            "Delete",
            questionDeleteLabel(ActionPermission.DIRECT, isOwner = false, questionDefault = false),
        )
    }

    @Test
    fun `owner always gets direct delete label regardless of non-owner permission`() {
        ActionPermission.entries.forEach { permission ->
            assertEquals(
                "Delete",
                questionDeleteLabel(permission, isOwner = true, questionDefault = false),
            )
        }
    }

    @Test
    fun `default question has no delete label until default deletion slice lands`() {
        ActionPermission.entries.forEach { permission ->
            assertNull(
                questionDeleteLabel(permission, isOwner = true, questionDefault = true),
            )
            assertNull(
                questionDeleteLabel(permission, isOwner = false, questionDefault = true),
            )
        }
    }

    @Test
    fun `pending question delete proposal matches only same question in pending state`() {
        val proposals = listOf(
            ClubProposal(
                id = "p1",
                kind = ProposalKind.DELETE_QUESTION,
                questionId = "q1",
                outcome = Outcome.PENDING,
            ),
            ClubProposal(
                id = "p2",
                kind = ProposalKind.DELETE_QUESTION,
                questionId = "q2",
                outcome = Outcome.APPROVED,
            ),
            ClubProposal(
                id = "p3",
                kind = ProposalKind.DELETE_ITEM,
                bookId = "b1",
                outcome = Outcome.PENDING,
            ),
        )
        assertTrue(hasPendingQuestionDeleteProposal(proposals, "q1"))
        assertFalse(hasPendingQuestionDeleteProposal(proposals, "q2"))
        assertFalse(hasPendingQuestionDeleteProposal(proposals, "b1"))
        assertFalse(hasPendingQuestionDeleteProposal(proposals, "missing"))
    }
}
