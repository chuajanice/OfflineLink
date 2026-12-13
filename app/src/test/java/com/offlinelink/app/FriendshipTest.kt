package com.offlinelink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendshipTest {
    @Test
    fun onlyAcceptedFriendsCanCommunicate() {
        assertTrue(Relationship.FRIEND.canCommunicate())
        Relationship.entries.filter { it != Relationship.FRIEND }.forEach {
            assertFalse(it.canCommunicate())
        }
    }

    @Test
    fun anIncomingRequestCannotBeAcceptedRemotelyWithoutLocalConsent() {
        val incoming = incomingFriendAction(null, Kind.REQUEST, keepOutgoing = true)
        assertEquals(Relationship.INCOMING, incoming)
        assertNull(incomingFriendAction(incoming, Kind.ACCEPT, keepOutgoing = true))
        assertNull(incomingFriendAction(null, Kind.ACCEPT, keepOutgoing = true))
        assertEquals(Relationship.FRIEND, incomingFriendAction(Relationship.OUTGOING, Kind.ACCEPT, keepOutgoing = true))
    }

    @Test
    fun crossedRequestsLeaveOneUserWithAnAcceptButton() {
        assertNull(incomingFriendAction(Relationship.OUTGOING, Kind.REQUEST, keepOutgoing = true))
        val recipient = incomingFriendAction(Relationship.OUTGOING, Kind.REQUEST, keepOutgoing = false)
        assertEquals(Relationship.INCOMING, recipient)
        assertFalse(Relationship.OUTGOING.canCommunicate())
        assertFalse(recipient!!.canCommunicate())
    }
}
