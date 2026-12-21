package com.ks.vault.data

import com.ks.vault.core.VaultRecord

fun Item.toRecord() = VaultRecord(
    kind = kind.name, title = title, notes = notes, site = site, username = username, password = password,
    idType = idType?.name, idNumber = idNumber, idName = idName, idIssued = idIssued, idExpires = idExpires,
    ticketType = ticketType?.name, fromPlace = fromPlace, toPlace = toPlace, travelDate = travelDate,
    travelTime = travelTime, bookingRef = bookingRef, seat = seat, pinned = pinned, syncId = syncId,
    createdAt = createdAt, updatedAt = updatedAt,
)

/** A new item (id 0); a record without a sync id keeps an empty one until the repository gives it one. */
fun VaultRecord.toItem() = Item(
    kind = ItemKind.valueOf(kind), title = title, notes = notes, site = site, username = username, password = password,
    idType = idType?.let(IdType::valueOf), idNumber = idNumber, idName = idName, idIssued = idIssued, idExpires = idExpires,
    ticketType = ticketType?.let(TicketType::valueOf), fromPlace = fromPlace, toPlace = toPlace, travelDate = travelDate,
    travelTime = travelTime, bookingRef = bookingRef, seat = seat, pinned = pinned, syncId = syncId,
    createdAt = createdAt, updatedAt = updatedAt,
)
