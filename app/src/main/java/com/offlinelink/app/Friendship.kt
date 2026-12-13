package com.offlinelink.app

internal fun Relationship.canCommunicate(): Boolean = this == Relationship.FRIEND

internal fun incomingFriendAction(current: Relationship?, kind: Kind, keepOutgoing: Boolean): Relationship? =
    when (kind) {
        Kind.REQUEST -> when {
            current == Relationship.FRIEND || current == Relationship.INCOMING -> null
            current == Relationship.OUTGOING && keepOutgoing -> null
            else -> Relationship.INCOMING
        }
        Kind.ACCEPT -> if (current == Relationship.OUTGOING) Relationship.FRIEND else null
        Kind.DECLINE -> if (current == Relationship.OUTGOING) Relationship.DECLINED else null
        Kind.REMOVE -> if (current != null) Relationship.REMOVED else null
        else -> error("Expected a friend action")
    }
