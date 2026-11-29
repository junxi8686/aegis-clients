// ── SHARED (phase 1) ─────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/i18n/Strings.kt.
// `android/app` depends on `com.aegis.chat:shared` and no longer carries a copy
// (the same class in two dex inputs is "defined multiple times"). One owner.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.i18n

/**
 * Every user-visible string in Aegis, in one flat Kotlin contract.
 *
 * Why not `strings.xml`? Aegis ships two clients — Android ([com.aegis.chat]) and
 * Compose Desktop (`aegis-clients/desktop`) — and `strings.xml` only exists on
 * Android. Keeping the copy in plain Kotlin means both clients can share the exact
 * same file set (`Lang`, `Strings`, `StringsXx`, `LocalStrings`) with zero changes.
 *
 * Conventions
 * -----------
 * * One member per line of copy; members are grouped by feature and the group
 *   order mirrors the screens a user walks through.
 * * Parameterised copy is a `fun`, never string concatenation:
 *   [chatMembersCount] instead of `n.toString() + " members"`.
 * * Placeholders are plain values; formatting (dates, sizes, durations) is done
 *   by the caller and passed in as a `String`.
 * * Every implementation must describe **every** member — the compiler enforces
 *   that, and `I18nCompletenessTest` enforces non-empty values and script rules.
 * * Brand names (`Aegis`, `ChatUI`, `Android`, `WebRTC`, `Monet`) stay as-is.
 *
 * Adding a language: copy the closest `StringsXx` object, translate, register it
 * in [Lang] and in [stringsFor].
 */
interface Strings {

    // --------------------------------------------------------------- Common actions and words
    val commonCancel: String
    val commonSave: String
    val commonDelete: String
    val commonConfirm: String
    val commonClose: String
    val commonSend: String
    val commonBack: String
    val commonRefresh: String
    val commonRetry: String
    val commonAdd: String
    val commonRemove: String
    val commonCopy: String
    val commonDone: String
    val commonSearch: String
    val commonAll: String
    val commonOnline: String
    val commonOffline: String
    val commonLoading: String
    val commonGotIt: String
    val commonLeave: String
    val commonJoin: String
    val commonApply: String
    val commonEdit: String
    val commonEnable: String
    val commonDisable: String
    val commonOn: String
    val commonOff: String
    val commonName: String
    val commonDescription: String
    val commonPassword: String
    val commonNickname: String
    val commonUnknown: String
    val commonMore: String
    val commonCollapse: String
    val commonCopied: String
    val commonCopyLink: String
    val commonCopiedLink: String
    val commonSelected: String

    // --------------------------------------------------------------- Bottom navigation and screen titles
    val navHome: String
    val navContacts: String
    val navMe: String
    val navSettings: String
    fun navHomeUnread(n: Int): String
    val scrChats: String
    val scrAddServer: String
    val scrServerDetails: String
    val scrServerSettings: String
    val scrServerAdmin: String
    val scrNotifications: String
    val scrChatBackground: String
    val scrThemeColor: String
    val scrNightMode: String
    val scrLanguage: String
    val scrAbout: String
    val scrFriendSettings: String
    val scrNewFriends: String
    val scrBlacklist: String
    val scrAddFriend: String
    val scrChatInfo: String
    val scrGroupInfo: String
    val scrScan: String
    val scrProfile: String
    val scrEditProfile: String
    val scrDevices: String
    val scrPosts: String
    val scrArchived: String
    val scrOtherAccounts: String
    val scrPrivacy: String
    val scrBackgroundRun: String
    val scrE2ee: String

    // --------------------------------------------------------------- Home: chat list, servers
    val homeNew: String
    val homeNewGroup: String
    val homeNewChannel: String
    val homeJoinRoom: String
    val homeFindFriends: String
    val homeNewChannelOrDm: String
    val homeEmptyRooms: String
    val homeEmptyRoomsHint: String
    val homeLoadingRooms: String
    fun homeLoadRoomsFailed(detail: String): String
    val homeEmptyChat: String
    val homeArchiveHint: String
    val homeArchivedEmpty: String
    val homeArchive: String
    val homeUnarchive: String
    val homeArchivedLabel: String
    val homeAnnouncement: String
    val homeMutedOn: String
    val homeMutedOff: String
    val homeMuteToastOn: String
    val homeMuteToastOff: String
    val homeRecentAdded: String
    fun homeRecentAddedHint(n: Int): String
    fun homeViewAllFriends(n: Int): String
    fun homeFriendsCount(n: Int): String
    fun homeContactsSubtitle(n: Int): String
    val homeOnlineFriends: String
    val homeSameServerMembers: String
    fun homeBlockedSummary(n: Int): String
    fun homeFriendRequestsPending(n: Int): String
    val homeFriendRequestsSub: String
    fun homeFailedMessages(n: Int): String
    val homeLoadingPlaceholder: String

    // --------------------------------------------------------------- Servers
    val serverAddress: String
    val serverNameOrAddress: String
    val serverConnect: String
    val serverConnecting: String
    val serverOfficial: String
    val serverOfficialTitle: String
    val serverOfficialTls: String
    val serverSelfHosted: String
    val serverNotConnected: String
    val serverConnectingShort: String
    val serverNotConnectedRetry: String
    val serverMenu: String
    val serverSwitchAccount: String
    val serverLeave: String
    val serverInviteQr: String
    val serverServerSettings: String
    val serverInfoNotFetched: String
    val serverInfo: String
    val serverVersion: String
    val serverRetention: String
    val serverRetentionForever: String
    val serverRegisterMode: String
    val serverRegOpen: String
    val serverRegInviteOnly: String
    val serverRegClosed: String
    val serverMaxMembers: String
    val serverUnlimited: String
    val serverAddressMissing: String
    val serverGoBackToAddress: String
    val serverHttpWarningTitle: String
    val serverHttpWarningBody: String
    val serverHttpWarningAdvice: String
    val serverPinMissingTitle: String
    val serverPinMissingBody: String
    val serverContinueAuth: String
    fun serverLoginTo(name: String): String
    val serverLoginToSelfHosted: String
    val serverRegClosedHint: String
    val serverRegInviteHint: String
    val serverAddPromptTitle: String
    val serverAddPromptBody: String
    val serverNoServers: String
    val serverNoServersHint: String
    fun serverAddedCount(n: Int): String
    val serverAddedHint: String
    fun serverMyServers(n: Int): String
    val serverMultipleAccountsHint: String
    val serverNoMatching: String
    val serverSearchServers: String
    val serverRefreshServers: String
    val serverOfficialCardHint: String
    val serverAddressField: String
    val serverAddressHint: String
    val serverScanToAdd: String
    val serverAddressFromAdmin: String
    val serverAddressCheckNote: String
    val serverQrInvite: String
    val serverQrTapToZoom: String
    val serverQrHint: String
    val serverQrEmpty: String
    val serverCopyLink: String
    val serverLinkCopied: String
    val appName: String

    // --------------------------------------------------------------- Sign in / sign up / account
    val authNickname: String
    val authNicknameHint: String
    val authPassword: String
    val authPasswordMin: String
    val authPasswordNoStore: String
    val authConfirmPassword: String
    val authInviteCode: String
    val authInviteCodeHint: String
    val authShowPassword: String
    val authHidePassword: String
    val authSignIn: String
    val authSignUp: String
    val authCreateAccount: String
    val authNoContactNeeded: String
    val authAccountManaged: String
    val authSigningIn: String
    val authSigningUp: String
    val authDoneEnterServer: String
    val authRecoverAccount: String
    val authNoRecoveryTitle: String
    val authNoRecoveryBody: String
    val authNoRecoveryAdvice: String
    val authTokenStoredTitle: String
    val authTokenStoredBody: String
    val authNicknameRequired: String
    val authPasswordMismatch: String
    val authInviteCodeRequired: String
    fun authSignedInAs(nickname: String): String
    fun authRegisteredAs(nickname: String): String
    fun authSignInFailed(reason: String): String
    val authSessionExpired: String
    val authSessionExpiredShort: String
    val authNoIdentityKey: String
    val authNoIdentityKeyAdvice: String
    val authNoIdentityKeyNewMessages: String
    val authNoIdentityKeyNewAdvice: String
    val authNoToken: String
    val authSignedOut: String
    val authPasswordless: String
    val authEnterPasswordToConfirm: String
    fun authTypeDeleteToConfirm(word: String): String
    val authAddressInvalid: String
    val authServerAlreadyAdded: String
    val authNoPendingAddress: String
    val authSaveServerFailed: String
    val authAndroidDevice: String
    fun authConnectionFailed(detail: String): String
    val authCannotConnect: String
    fun authCannotConnectBody(server: String, reason: String): String
    val authVerifyLoginFailed: String
    fun authVerifyLoginFailedBody(reason: String): String
    fun authGenerateKeyFailed(detail: String): String
    val authRevokeCurrentLogin: String
    val authSignOutConfirmTitle: String
    fun authSignOutConfirmBody(server: String): String
    val authSignOutConfirmBody2: String
    fun authLeftServer(name: String): String
    val authDeleteAccount: String
    val authDelete: String
    val authDeleteWarn: String
    val authDeleteWarn2: String
    val authDeleteConfirm: String
    val authDeleted: String
    val authOwnerMustTransfer: String
    val authSwitchAccount: String
    val authLoginWhichAccount: String
    val authLoginWithOther: String
    val authOtherAccountsSub: String
    val authOtherAccountsHint: String
    val authOtherAccountsNotify: String
    val authOtherAccountsNotifySub: String
    fun authLoggedInCount(n: Int): String
    fun authLoggedInCountShort(n: Int): String
    fun authNewMessagesCount(n: Int): String
    val authNoNewMessages: String
    fun authFirstUnreadNotice(server: String, nickname: String, n: Int): String
    val authNoServerLoginFirst: String
    fun authNoServerLoginFirstAction(action: String): String
    val authAccountGone: String

    // --------------------------------------------------------------- Chat screen
    val chatInputHint: String
    val chatSend: String
    val chatAttach: String
    val chatMembers: String
    val chatChatInfo: String
    val chatVoiceMessage: String
    val chatPicture: String
    val chatFile: String
    val chatLoadingHistory: String
    fun chatLoadHistoryFailed(detail: String): String
    val chatLoadMoreHistory: String
    val chatSearchMessages: String
    val chatTyping: String
    val chatTypingThey: String
    val chatTypingSomeone: String
    fun chatMembersCount(n: Int): String
    val chatMembersLoading: String
    fun chatOnlineCount(n: Int): String
    val chatVoiceCall: String
    val chatVideoCall: String
    val chatInvite: String
    val chatInviteMembers: String
    fun chatInviteMembersTitle(room: String): String
    val chatSecretChat: String
    val chatAutoDeletePrefix: String
    fun chatMembersTitle(n: Int): String
    fun chatInfoTitle(n: Int): String
    val chatGroupInfoManage: String
    val chatNotInRoom: String
    val chatNotInAnyRoom: String
    val chatRoomDeleted: String
    val chatMemberGone: String
    val chatChannelAdminOnly: String
    fun chatChannelAdminOnlyRead(role: String): String
    fun chatPinnedLoadFailed(detail: String): String
    val chatSearchTitle: String
    val chatSearchHint: String
    val chatSearchEmpty: String
    fun chatSearchNoMatchFor(query: String): String
    fun chatSearchHits(n: Int, ms: Long): String
    val chatSearchKeywordEmpty: String
    fun chatSearchRoom(id: String): String
    val chatIndexFailed: String
    val chatIndexBuilding: String
    fun chatIndexStats(n: Int, size: String): String
    fun chatIndexUnavailable(detail: String): String
    val chatSearchTypeMessage: String
    val chatSearchTypeFriend: String
    val chatSearchTypeGroup: String
    val chatSearchAllRooms: String
    val chatSearchSelectedRoom: String
    val chatSearchRecentRooms: String
    val chatSearchNoRooms: String
    val chatSearchClear: String
    val chatSearchFriendsEmpty: String
    val chatSearchGroupsEmpty: String
    val chatSearchAllTypes: String
    val chatEmptyState: String
    val authDeleteConfirmWord: String

    // --------------------------------------------------------------- Messages
    val msgActions: String
    val msgCopy: String
    val msgReply: String
    val msgEdit: String
    val msgPin: String
    val msgUnpin: String
    val msgForward: String
    val msgDelete: String
    fun msgReplyingTo(name: String): String
    val msgCancelReply: String
    fun msgPinnedCount(n: Int): String
    val msgPinnedTitle: String
    val msgEditTitle: String
    val msgEditHint: String
    val msgDeleteForMe: String
    val msgDeleteForAll: String
    val msgDeleteTitle: String
    val msgDeleteBody: String
    val msgDeleteForMeHint: String
    val msgDeleteForAllHint: String
    val msgForwardTo: String
    val msgForwardNoRooms: String
    fun msgForwardedFrom(sender: String): String
    val msgForwardedBadge: String
    fun msgForwardedToast(title: String): String
    val msgUnencrypted: String
    val msgCannotDecrypt: String
    val msgEdited: String
    val msgPinned: String
    val msgSending: String
    val msgSendingEllipsis: String
    val msgSendFailed: String
    val msgSendFailedTapRetry: String
    val msgReadByPeer: String
    val msgSubmitted: String
    fun msgPendingNote(note: String): String
    val msgDeletePendingTitle: String
    val msgDeletePendingBody: String
    val msgImage: String
    val msgImageLost: String
    val msgEncryptedImage: String
    val msgCannotDecryptAttachment: String
    val msgCannotDecryptAttachmentRetry: String
    val msgCannotDecryptNoIdentity: String
    val msgCannotDecryptTampered: String
    fun msgAttachmentDownloadFailed(detail: String): String
    val msgFile: String
    val msgDownloadFile: String
    val msgMessage: String
    val msgOriginalDeleted: String
    val msgOriginalDeletedShort: String
    val msgDeletedBySelf: String
    val msgDeletedByOther: String
    val msgDeletedPlaceholder: String
    val msgDeletedForAllToast: String
    val msgDeletedForMeToast: String
    val msgEditedToast: String
    val msgPinnedToast: String
    val msgUnpinnedToast: String
    val msgVoiceLoadFailed: String
    val msgVoicePlayFailed: String
    fun msgVoicePlayFailedDetail(detail: String): String
    val msgVoicePause: String
    val msgVoicePlay: String
    val msgRecordVoice: String
    val msgRecordingHint: String
    val msgStopAndSend: String
    val msgImageDecodeFailed: String
    fun msgImageLoadFailed(detail: String): String
    val msgImageLoadFailedRetry: String
    val msgViewImage: String
    val msgAttachmentEmpty: String
    fun msgAttachmentTooLarge(mb: Int): String
    val msgEncryptionRequired: String
    val msgUploadIncomplete: String
    val msgNoRoomKey: String
    val msgAttachmentEncryptFailed: String
    fun msgNotSent(content: String): String
    val msgSomeFailed: String
    val msgSendException: String
    val msgCannotDecryptThis: String
    val msgForwardOriginalFailed: String
    val msgForwardTargetMissing: String
    val msgForwardTargetUnencrypted: String
    val msgForwardTargetNoKey: String
    val msgReplyTooOld: String

    // --------------------------------------------------------------- Groups and channels
    val groupOwner: String
    val groupAdmin: String
    val groupMember: String
    val groupChannel: String
    val groupGroup: String
    fun groupMemberCount(n: Int): String
    val groupNeedsApproval: String
    val groupCreatorDeleted: String
    fun groupCreatorIs(name: String): String
    val groupSyncing: String
    val groupLabel: String
    fun groupOwnerDeletedWithCount(n: Int): String
    fun groupOwnerWithCount(name: String, n: Int): String
    val groupNoDescription: String
    val groupStateAdminOnly: String
    val groupStateEveryone: String
    val groupEditNameDesc: String
    val groupPermissions: String
    val groupAdminOnlyPost: String
    val groupAdminOnlyPostSub: String
    val groupAllowPin: String
    val groupAllowInvite: String
    val groupAllowRemove: String
    val groupAllowEditInfo: String
    val groupAllowDeleteOthers: String
    val groupJoinApproval: String
    val groupJoinApprovalSub: String
    fun groupJoinRequests(n: Int): String
    val groupNoJoinRequests: String
    val groupApplyToJoin: String
    val groupApprove: String
    val groupReject: String
    val groupInviteLink: String
    val groupInviteQr: String
    val groupInviteLinkCopied: String
    val groupResetLink: String
    val groupInviteNeedsApproval: String
    val groupInviteDirect: String
    val groupCreateInviteLink: String
    fun groupMembersTitle(n: Int): String
    val groupAddMembers: String
    val groupSearchMember: String
    val groupNoMatchingMember: String
    val groupLeaveChannel: String
    val groupLeaveGroup: String
    val groupDeleteChannel: String
    val groupDeleteGroup: String
    val groupEditInfo: String
    val groupName: String
    val groupDescription: String
    val groupFriendNickname: String
    val groupChooseFromFriends: String
    val groupInviteOnlyFriendsHint: String
    val groupInviteToJoin: String
    val groupRemoveMemberTitle: String
    fun groupRemoveMemberBody(nickname: String): String
    val groupLeaveConfirm: String
    val groupDeleteConfirm: String
    val groupDeleteForever: String
    fun groupMe(name: String): String
    val groupMakeAdmin: String
    val groupDismissAdmin: String
    val groupRemoveMember: String
    val groupNewGroup: String
    val groupGroupName: String
    val groupDescriptionOptional: String
    val groupJoinNeedsApproval: String
    val groupCreate: String
    val groupJoinTitle: String
    val groupInviteLinkOrCode: String
    val groupInviteLinkHint: String
    val groupPreview: String
    fun groupMemberCountWith(current: String, n: Int): String
    val groupNeedsAdminApproval: String
    val groupAlreadyMember: String
    val groupApplyMessage: String
    val groupSearchByName: String
    val groupSearchExample: String
    val groupSearching: String
    val groupNeedsApprovalShort: String
    val groupSubmitApplication: String
    fun groupLoadGroupsFailed(detail: String): String
    val groupNameRequired: String
    val groupCreateFailed: String
    val groupJoinHintRequired: String
    val groupJoinFailed: String
    val groupJoinSubmitted: String
    val groupNoMatchingRoom: String
    fun groupInvitedToast(nickname: String, room: String): String
    fun groupRemovedToast(nickname: String): String
    val groupInfoSaved: String
    val groupPermissionsUpdated: String
    val groupJoinApprovalOn: String
    val groupJoinApprovalOff: String
    fun groupPromotedToast(nickname: String): String
    fun groupDemotedToast(nickname: String): String
    val groupInviteLinkReset: String
    val groupInviteLinkCreated: String
    fun groupRequestApproved(nickname: String): String
    fun groupRequestRejected(nickname: String): String
    fun groupLeftChannel(name: String): String
    fun groupDeletedChannel(name: String): String
    val groupInviteCodeEmpty: String
    val groupRoomIdEmpty: String
    val groupNicknameEmpty: String
    val groupOnlyOwnerRemove: String

    // --------------------------------------------------------------- Friends and contacts
    fun friendNicknameLabel(name: String): String
    val friendAccountDeleted: String
    val friendAccountDeletedNote: String
    val friendMessage: String
    val friendShareCard: String
    val friendCopyId: String
    val friendIdCopied: String
    val friendNicknameCopied: String
    val friendNicknameCopiedReadOnly: String
    val friendVoiceCall: String
    val friendVideoCall: String
    val friendRemark: String
    val friendRemarkUnset: String
    fun friendRemarkSaved(remark: String): String
    val friendRemarkCleared: String
    fun friendRemarkSaveFailed(detail: String): String
    val friendNickname: String
    val friendAnonId: String
    val friendCopy: String
    val friendServer: String
    val friendBlockedHere: String
    val friendBlockedHereSub: String
    val friendBlockThisUser: String
    val friendBlockThisUserSub: String
    val friendDeleteFriend: String
    val friendDeleteFriendSub: String
    val friendPosts: String
    val friendPostsFromServer: String
    val friendNoPosts: String
    val friendBlockUserTitle: String
    fun friendDeleteConfirm(name: String): String
    fun friendBlockConfirm(name: String): String
    val friendEditContact: String
    val friendRemarkNotSet: String
    val friendShareContact: String
    val friendQrOrLink: String
    val friendEnableSecretChat: String
    val friendEnableSecretChatSub: String
    val friendAutoDeleteMessages: String
    val friendBlockedSwitchSub: String
    val friendBlockSwitch: String
    val friendBlockSwitchSub: String
    val friendDeleteSwitchSub: String
    val friendSaving: String
    val friendSaveNote: String
    val friendBlockTitle: String
    val friendBlock: String
    val friendAvatar: String
    val friendOnline: String
    val friendLastSeenPrefix: String
    val friendLastSeenUnknown: String
    val friendSameServer: String
    val friendNoSignature: String
    fun friendJoined(date: String): String
    fun friendLastSeenMinutes(n: Int): String
    fun friendLastSeenToday(time: String): String
    fun friendLastSeenYesterday(time: String): String
    fun friendRetryWith(reason: String): String
    val friendSetAlias: String
    val friendAliasHint: String
    val friendSavingAlias: String
    val friendAddByNickname: String
    val friendAddHint: String
    val friendTargetNickname: String
    val friendVerifyMessage: String
    val friendVerifyMessageHint: String
    val friendSendingVerify: String
    val friendSendVerify: String
    val friendMyQr: String
    val friendMyQrHint: String
    val friendMyQrEmpty: String
    val friendMyFriendQr: String
    val friendMyLinkCopied: String
    val friendCopyMyLink: String
    val friendNewFriendsTip: String
    fun friendVerifications(n: Int): String
    fun friendPending(n: Int): String
    val friendNoVerifications: String
    val friendUnknownUser: String
    val friendWantsToAdd: String
    val friendAccept: String
    val friendDecline: String
    fun friendSentCount(n: Int): String
    val friendWaitingVerify: String
    fun friendListCount(n: Int): String
    val friendEmptyHint: String
    val friendCanChat: String
    val friendBlockAction: String
    fun friendBlockedCount(n: Int): String
    val friendNoBlocked: String
    val friendBlockedNote: String
    val friendUnblock: String
    val friendBlockedList: String
    val friendBlockedListSub: String
    fun friendRequestSent(nickname: String): String
    fun friendAdded(nickname: String): String
    val friendRequestRejected: String
    fun friendDeleted(nickname: String): String
    fun friendBlockedToast(nickname: String): String
    fun friendUnblockedToast(nickname: String): String
    fun friendBlockFailed(detail: String): String
    fun friendUnblockFailed(detail: String): String
    fun friendDeleteFailed(detail: String): String
    val friendSendFailed: String
    val friendVerifyUnsupported: String
    fun friendNicknameChanged(nickname: String): String
    val friendNicknameRequired: String
    val friendMemberIncomplete: String
    val friendDmOpenFailed: String
    val friendDmOpenFailedShort: String
    val friendSecretChatOn: String
    val friendSecretChatOff: String
    val friendAutoDeleteOff: String
    fun friendAutoDeleteOn(value: String): String
    val friendContactQr: String
    fun friendContactQrHint(nickname: String): String
    val friendContactLinkCopied: String

    // --------------------------------------------------------------- Settings
    val setGeneral: String
    val setServerSection: String
    val setAccountSecurity: String
    val setHelpFeedback: String
    val setOther: String
    val setRealtimeBackground: String
    val setRealtimeBackgroundSubOn: String
    val setRealtimeBackgroundSubOff: String
    val setNotifications: String
    val setNotificationsSavedLocally: String
    val setNotificationPermissionOn: String
    val setNotificationPermissionOff: String
    val setNotificationsAllowedBody: String
    val setNotificationsBlockedBody: String
    val setNotificationsAllowHint: String
    val setRequestNotificationPermission: String
    val setGoToSystemSettings: String
    val setNotifyWhich: String
    val setNotifyDirect: String
    val setNotifyChannel: String
    val setNotifyGroup: String
    val setNotifyMethod: String
    val setNotifySound: String
    val setNotifyVibration: String
    fun setNotifySummary(summary: String): String
    val setNotifySavedNote: String
    val setBackgroundRun: String
    val setBackgroundRunIntro: String
    val setIgnoreBatteryOptimization: String
    val setIgnoreBatteryOptimizationSub: String
    val setSamsungPath: String
    fun setSamsungHint(app: String): String
    val setXiaomiPath: String
    val setXiaomiHint: String
    val setHuaweiPath: String
    val setHuaweiHint: String
    val setOppoPath: String
    val setOppoHint: String
    val setAppDetails: String
    fun setAppDetailsHint(app: String): String
    val setGoToSettings: String
    val setChatBackground: String
    val setChatBackgroundSub: String
    val setChatBackgroundBody: String
    val setThemeDefault: String
    val setCustomImage: String
    val setCustomImageLocal: String
    val setFollowThemeNoImage: String
    val setChooseFromGallery: String
    val setChangeImage: String
    val setRemoveImage: String
    val setSavingImage: String
    val setBackgroundLocalNote: String
    val setRestoreDefaultBackground: String
    val setFollowTheme: String
    val setChatBackgroundPreview: String
    val setOverlayPreview: String
    val setNoImageChosen: String
    val setImageReadFailed: String
    val setThemeColor: String
    val setThemeColorGlobal: String
    val setMonetFollowWallpaper: String
    val setBaselineBlue: String
    val setMonetBody: String
    val setBaselineBody: String
    val setMonetSwitch: String
    val setMonetSwitchSub: String
    val setMonetRequiresAndroid12: String
    val setCurrentPalette: String
    val setPrimary: String
    val setContainer: String
    val setSurface: String
    val setThemeColorNote: String
    val setNightMode: String
    val setNightFollowSystem: String
    val setNightOff: String
    val setNightScheduled: String
    val setNightScheduledHint: String
    fun setNightLabelNote(label: String): String
    val setPrivacySecurity: String
    val setE2eeOnLocal: String
    val setE2eeOffDevice: String
    val setE2eeEnabled: String
    val setE2eeBody: String
    val setE2eeAlgorithmKeys: String
    val setE2eeContentEncryption: String
    val setE2eeContentEncryptionValue: String
    val setE2eeKeyDistribution: String
    val setE2eeKeyDistributionValue: String
    val setE2eeIdentityKey: String
    val setE2eeIdentityKeyKeystore: String
    val setE2eeIdentityKeyPrivateStorage: String
    val setE2eeServerVisible: String
    val setE2eeServerVisibleValue: String
    val setE2eeRoomKey: String
    val setE2eeEpochBody: String
    val setE2eeNoRooms: String
    val setE2eeRoomKeyMissing: String
    val setE2eeRoomKeySaved: String
    val setE2eeRoomKeySavedCreatorOnly: String
    val setE2eeRotate: String
    val setE2eeDecryptNote: String
    fun setE2eeRotateToast(room: String): String
    val setE2eeRotateFailed: String
    fun setE2eeRotateFailedReason(detail: String): String
    val setE2eeRotatedEpoch: String
    val setE2eeResynced: String
    val setHelpExport: String
    val setHelpExportSub: String
    fun setExportFailed(detail: String): String
    val setExportDone: String
    val setExportWriteFailed: String
    val setSwitchAccountSub: String
    val setLogout: String
    val setDeleteAccount: String
    val setDeleteAccountSub: String
    val setBlocklist: String
    val setBlocklistEmpty: String
    val setLanguage: String
    val setLanguageSub: String
    val setLanguageDialogTitle: String
    val setLanguageFollowSystem: String
    val setLanguageRestartHint: String
    fun setVersionSelfHosted(version: String): String
    fun setVersionChatUi(version: String): String
    val setNotificationGuideTitle: String
    fun setNotificationGuideBody(app: String): String
    fun setSignatureSaveFailed(reason: String): String
    val setProfileSaved: String
    val setProfileLoadFailed: String
    fun setServerOfUser(server: String, address: String): String

    // --------------------------------------------------------------- Server admin
    val adminTitle: String
    val adminSubtitle: String
    val adminRefreshStats: String
    val adminRefreshFailedKeep: String
    val adminRuntime: String
    val adminUsersMessages: String
    val adminStorageRetention: String
    val adminNoStats: String
    val adminNoStatsHint: String
    val adminCpu: String
    val adminMemory: String
    val adminUptime: String
    val adminUsers: String
    val adminMessages: String
    val adminChannels: String
    val adminGroups: String
    val adminDirectChats: String
    val adminMessageRetention: String
    val adminNeverFetched: String
    val adminTransferOwner: String
    val adminTransferOwnerSub: String
    val adminSelectMember: String
    fun adminAutoRefresh(seconds: Int): String
    val adminRefreshingKeep: String
    val adminFetchingStatus: String
    fun adminLastUpdated(clock: String): String
    val adminAutoRefreshPaused: String
    val adminLoadHigh: String
    val adminLoadStable: String
    val adminDataUsage: String
    fun adminUsedPercent(percent: Int): String
    val adminNoCapacity: String
    val adminJustStarted: String
    fun adminUptimeDays(days: Int): String
    fun adminUptimeHours(hours: Int): String
    fun adminUptimeMinutes(minutes: Int): String
    val adminOnlineUsers: String
    val adminServerLatency: String
    val adminConnections: String
    val adminTransferBody: String
    val adminTransferSearch: String
    val adminNoMatchingMember: String
    val adminTransferConfirm: String
    val adminIrreversible: String
    val adminOwnerRole: String
    val adminTransferFailed: String
    val adminTransferNeedNickname: String
    fun adminOwnerTransferred(nickname: String): String
    val adminServerSettingsTitle: String
    val adminRuntimeSettings: String
    val adminServerName: String
    val adminServerNameSavedHint: String
    val adminMemberCap: String
    val adminMemberCapHint: String
    val adminOpen: String
    val adminRetentionDays: String
    val adminRetentionDaysHint: String
    val adminInviteCodeBlank: String
    val adminSaveSettings: String
    val adminSaving: String
    fun adminSaveFailed(detail: String): String
    val adminSettingsSaved: String
    val adminSettingsPersisted: String
    val adminOnlyOwner: String
    val adminNotOwner: String
    val adminOnlyOwnerEdit: String
    val adminLoadingSettings: String
    fun adminLoadSettingsFailed(detail: String): String
    val adminServerAvatar: String
    val adminServerAvatarHint: String
    val adminServerAvatarOwner: String
    val adminChangeAvatar: String
    val adminNameEmpty: String
    val adminCapInvalid: String
    val adminRetentionInvalid: String
    val adminSavedEffective: String
    fun adminStatsLoadFailed(detail: String): String

    // --------------------------------------------------------------- Calls
    val callIncomingVideo: String
    val callIncomingVoice: String
    val callInviteVideo: String
    val callInviteVoice: String
    val callDecline: String
    val callAnswer: String
    val callAnswerMicHint: String
    val callEncryptedWebrtc: String
    val callConnecting: String
    val callCalling: String
    val callWaitingAnswer: String
    val callCancel: String
    val callInProgress: String
    val callPeer: String
    val callUnmuteMic: String
    val callMuteMic: String
    val callSpeaker: String
    val callHangUp: String
    val callCameraOff: String
    val callCameraOn: String
    val callFlipCamera: String
    fun callDurationLabel(duration: String): String
    val callAlreadyInCall: String
    fun callStartFailed(detail: String): String
    val callStartUnavailable: String
    val callCannotStart: String
    val callAnswerUnavailable: String
    fun callAnswerFailed(detail: String): String
    val callNeedLogin: String
    val callCameraDeniedVoice: String
    val callRecordingStartFailed: String
    val callRecordingRetry: String
    val callVoiceSentEncrypted: String
    val callVoiceNeedsMic: String
    val callEnded: String
    val callEndedSelf: String
    val callEndedPeer: String
    val callDeclinedSelf: String
    val callDeclinedPeer: String
    val callPeerBusy: String
    val callNoAnswer: String
    val callMissed: String
    val callUnreachable: String
    val callNoPermission: String
    val callSignalDisconnected: String
    val callFailed: String
    val callUserNotFound: String
    val callUserOffline: String
    val callUserDeclined: String
    val callNotFriends: String
    fun callUnreachableCode(code: String): String
    val callUseHangUp: String
    val callNotReady: String
    val callOfferFailed: String
    val callSignalingClosed: String
    val callIncomingIncomplete: String
    val callAnswerCreateFailed: String
    val callSignalingClosedAnswer: String
    val callMediaTimeout: String
    val callMediaFailed: String
    val callMediaDisconnected: String
    val callFlipUnsupported: String
    val callAnswerEmpty: String
    val callEngineUnavailable: String
    val callAudioInitFailed: String
    val callCameraFallbackVoice: String
    fun callPermissionNeeded(permissions: String, action: String): String
    val callPermissionMic: String
    val callPermissionCamera: String
    val callPermissionBluetooth: String
    val callPermissionNotification: String
    val callNotificationIncoming: String
    val callNotificationIncomingBody: String
    val callNotificationOngoing: String
    val callNotificationOngoingBody: String
    val callNotificationUnknownContact: String
    val callNotificationVideoStarting: String
    val callNotificationVoiceStarting: String
    val callNotificationVideoOngoing: String
    val callNotificationVoiceOngoing: String
    val callNotificationOneToOne: String

    // --------------------------------------------------------------- Notifications and background
    fun notifNewMessages(n: Int): String
    val notifChatMessages: String
    val notifChatMessagesDesc: String
    val notifConnectionChannel: String
    val notifConnectionChannelDesc: String
    val notifBackgroundCheck: String
    val notifBackgroundCheckDesc: String
    fun notifUnreadCount(n: Int): String
    val notifNewMessage: String
    fun notifTotalNew(n: Int): String
    fun notifMoreChats(n: Int): String
    fun notifChatsWithNew(n: Int): String
    fun notifOpenToView(n: Int): String
    val notifRealtimeOn: String
    val notifConnecting: String
    val notifKeepingConnection: String
    /**
     * 前台服务那条常驻通知的正文：**只写静态内容**，绝不写「正在连接 / 已连接 /
     * 断线重连」这类随状态变化的话（用户明确要求连接状态不进系统通知）。
     */
    val notifConnectionIdle: String
    val notifImagePreview: String
    val notifImagePreviewBracketed: String
    fun notifImageWithText(text: String): String
    fun notifPreviewUnread(text: String, n: Int): String
    val bgPersistentRequired: String
    val bgCheckNow: String
    val bgDisconnectedReconnect: String
    val bgBatteryLimits: String
    val bgBatteryOn: String
    val bgCheckNowReconnect: String
    val bgConnected: String
    val bgDisconnected: String
    val bgRetrySoon: String
    val bgRetryEveryMinute: String
    fun bgRetryIn(seconds: Int, attempt: Int): String
    fun bgReconnecting(attempt: Int): String
    val bgReconnectingEllipsis: String
    fun bgReconnectingSeconds(seconds: Int): String
    fun bgDisconnectedSeconds(seconds: Int): String
    fun bgServerEvent(code: String): String
    fun bgOutboxRetry(attempt: Int, max: Int): String
    fun bgOutboxStopped(attempts: String, max: Int): String
    val bgGuideRedisplay: String
    val bgGuideHint: String
    val notifGuideTitle: String
    val notifGuideAllGood: String
    val notifGuideNotifAllowed: String
    val notifGuideNotifDenied: String
    val notifGuideBackgroundFree: String
    val notifGuideBackgroundLimited: String
    val notifGuideLiveOn: String
    val notifGuideHeadline: String
    val notifGuideBody: String
    fun notifGuideDetected(family: String, hint: String): String
    val notifAllow: String
    val notifAllowedBody: String
    val notifDeniedBody: String
    val notifOpenSystemSettings: String
    val notifOpenedSettings: String
    val notifNoSettingsPage: String
    val notifIgnoreBattery: String
    val notifBatteryFree: String
    val notifBatteryFrozen: String
    fun notifJumpTo(label: String): String
    val notifNoBatteryPage: String
    val notifLiveConnection: String
    val notifLiveOnBody: String
    val notifLiveOffBody: String
    fun notifAutoStartManage(family: String): String
    fun notifJumped(label: String): String
    val notifNoEntry: String
    val notifCheckNowAction: String
    val notifCheckNowBody: String
    val notifCheckStarted: String
    val notifCheckThrottled: String
    fun notifManualSteps(family: String): String
    val notifManualStepsBody: String
    val notifLiveExplanation: String
    val notifStatusSet: String
    val notifStatusNeedsSetup: String

    // --------------------------------------------------------------- Errors and network failures
    val errNetwork: String
    val errConnectTimeout: String
    val errConnectFailed: String
    val errUnparsableData: String
    val errBadCredentials: String
    val errNicknameTaken: String
    val errNicknameInvalid: String
    val errBadRequest: String
    val errRegistrationClosed: String
    val errInviteOnly: String
    val errInviteCodeWrong: String
    val errServerFull: String
    val errEndpointMissing: String
    val errUserNotFound: String
    val errRoomGone: String
    val errMessageGone: String
    val errMessageDeletedNoEdit: String
    val errNotMember: String
    val errNotFriends: String
    val errAlreadyFriends: String
    val errFriendRequestPending: String
    val errAlreadyPending: String
    val errFriendRequestGone: String
    val errFriendRequestHandled: String
    val errBlocked: String
    val errAlreadyMember: String
    val errRoomFull: String
    val errNameTaken: String
    val errPasswordRequired: String
    val errWrongPassword: String
    val errMemberGone: String
    val errCannotRemoveSelf: String
    val errOnlyCreatorManages: String
    val errMessageTooLong: String
    val errBadDeleteMode: String
    val errAttachmentInvalid: String
    val errAttachmentGone: String
    val errPostGone: String
    val errDeviceGone: String
    val errImageTooLarge: String
    val errPermissionDenied: String
    val errConflict: String
    val errPinMismatch: String
    val errCertUnverified: String
    val errPayloadTooLarge: String
    fun errServerError(status: Int): String
    fun errRequestFailed(code: String): String
    val errUploadEmpty: String
    val errUploadFailed: String
    val errEmptyAttachment: String
    val errAttachmentTooLargePreview: String
    fun errBuiltinCertUnreadable(detail: String): String
    val errBuiltinCertParseFailed: String
    val errMissingClientCert: String
    val errServerNoCert: String
    val errPinningFailed: String
    val errSignalingNotConnected: String
    val errConnectionClosed: String
    val errTlsHandshake: String
    val errConnectFailedShort: String
    val errEventParse: String
    val errQrEmpty: String
    fun errUrlInvalid(text: String): String
    fun errLinkInvalid(text: String): String
    val errInviteNoServer: String
    fun errInviteServerUnknown(server: String): String
    val errInviteNoCode: String
    val errQrNoNickname: String
    fun errUnknownQrLink(text: String): String
    val errUpgradeApp: String
    val errSomeFeaturesUnavailable: String
    fun errClientTooOld(min: String, current: String): String
    fun errServerTooOld(api: String): String
    fun errHttpStatus(status: Int): String

    // --------------------------------------------------------------- Time and counts
    val timeJustNow: String
    val timeJustUpdated: String
    val timeYesterday: String
    fun timeLastActiveAt(time: String): String
    val timeLastActiveUnknown: String
    fun timeMinutesAgo(n: Int): String
    fun timeDays(n: Int): String
    fun timeHours(n: Int): String
    fun timeMinutes(n: Int): String
    fun timeSeconds(n: Int): String

    // --------------------------------------------------------------- Appearance, media, scanning
    val uiAccentTeal: String
    val uiAccentSky: String
    val uiAccentViolet: String
    val uiAccentWarmOrange: String
    val uiAccentHerbGreen: String
    val uiAccentFollowTheme: String
    val uiAccentMonet: String
    fun uiAccentFollowThemeWith(label: String): String
    val uiDirectChat: String
    val uiAllOff: String
    val uiAllOnSoundVibration: String
    val uiAllOn: String
    val uiEnabledPrefix: String
    val uiGalleryUnavailable: String
    val uiFilePickerUnavailable: String
    val uiNoCameraPermission: String
    val uiCaptureFailed: String
    val uiCameraPermissionHint: String
    fun uiNoCameraApp(name: String): String
    val uiTempPhotoFailed: String
    val uiCameraUnavailable: String
    val uiFileOpenFailed: String
    val uiFileEmpty: String
    val uiFileReadFailed: String
    val uiNoAppForFile: String
    val uiAvatar: String
    val uiImage: String
    val uiImageFailedRetry: String
    val scanSubtitle: String
    val scanAlignHint: String
    val scanRecognizing: String
    val scanNoCamera: String
    val scanNoCameraHint: String
    val scanOpenSettings: String
    val scanRequestAgain: String
    val scanCopy: String
    val scanRescan: String
    val scanNotRecognised: String
    val scanGallery: String
    val scanManualAddress: String
    val scanSupported: String
    val scanPrivacyNote: String
    fun scanCameraStartFailed(detail: String): String
    val scanServerDetected: String
    fun scanServerDetectedBody(address: String): String
    val scanAddThisServer: String
    val scanFriendQrOtherServer: String
    fun scanFriendQrOtherServerBody(server: String): String
    val scanAddAndLoginFirst: String
    val scanAddThatServer: String
    fun scanFriendDetected(nickname: String): String
    val scanFriendDetectedNoLogin: String
    val scanFriendDmHint: String
    val scanOpenDm: String
    val scanGroupInviteDetected: String
    val scanGroupInviteNoLogin: String
    val scanGroupInviteOtherServer: String
    fun scanGroupInviteOtherServerBody(server: String): String
    val scanAddThatServerAndLogin: String
    val scanGroupInviteHint: String
    val scanOpenGroupInvite: String
    val scanQrDetected: String
    val scanQrDetectedBody: String
    val scanImageReadFailed: String
    val scanNoQrInImage: String
    val scanNeedLoginForFriendQr: String
    val scanOpenDmFailed: String

    // --------------------------------------------------------------- Posts (server timeline)
    val postsActionTitle: String
    val postsPublish: String
    val postsPublishWithImage: String
    val postsBody: String
    val postsHint: String
    val postsImageToPublish: String
    val postsRemoveImage: String
    val postsGallery: String
    val postsCamera: String
    val postsPublishing: String
    val postsPublishAction: String
    val postsPublished: String
    fun postsPublishFailed(detail: String): String
    val postsEmpty: String
    val postsEmptyArchived: String
    val postsEmptyHint: String
    val postsEmptyArchivedHint: String
    val postsRefresh: String
    fun postsLoadFailed(detail: String): String
    val postsArchive: String
    val postsRestore: String
    val postsDelete: String
    val postsArchiveTitle: String
    val postsArchivedToast: String
    val postsRestoredToast: String
    val postsDeletedToast: String
    val postsDeleteFailedToast: String
    val postsArchiveFailed: String
    val postsRestoreFailed: String
    fun postsActionFailed(detail: String): String
    val postsNeedLogin: String
    val postsNeedTextOrImage: String
    val postsImageReadFailed: String
    val postsImageStillTooLarge: String

    // --------------------------------------------------------------- Profile, devices, about
    val profileEditProfile: String
    val profileEditSub: String
    val profileDevicesSub: String
    val profileAnonId: String
    val profileShowAfterLogin: String
    val profileServerPosts: String
    val profileSetPhoto: String
    fun profileLoggedInServer(server: String): String
    val profileLoggedIn: String
    val profileEditInfo: String
    val profileSetPhotoFromGallery: String
    val profileYourName: String
    val profileNicknameSaveHint: String
    val profileBio: String
    val profileBioHint: String
    fun profileBioCount(length: Int, max: Int): String
    val profilePersonalInfo: String
    val profileUsername: String
    fun profileUsernameIsLogin(name: String): String
    /**
     * 「个人信息 → 用户名」那一行的副标题：**只读**。
     *
     * 原来是「… 可在这里修改」，但这一行点不动（昵称在上面那个输入框里改），
     * 提示与实际行为相反，用户点了几次以为是坏的。改成纯展示。
     */
    fun profileUsernameReadOnly(name: String): String
    /** 用户名下面那行硬说明：登录用的是服务器分配的数字 ID，不能改。 */
    val profileIdUnchangeable: String
    val profileServerMembers: String
    val profileChangePhoto: String
    val devicesSub: String
    val devicesRefresh: String
    val devicesRealList: String
    val devicesBody: String
    fun devicesLoadFailed(detail: String): String
    fun devicesLoggedInCount(n: Int): String
    val devicesRevokeOthers: String
    fun devicesRefreshFailed(detail: String): String
    val devicesNote: String
    val devicesNameNote: String
    val devicesRevokeCurrentTitle: String
    val devicesRevokeTitle: String
    fun devicesRevokeCurrentBody(name: String): String
    fun devicesRevokeBody(name: String): String
    val devicesRevoke: String
    val devicesRevokeOthersTitle: String
    val devicesRevokeOthersBody: String
    val devicesRevokeAll: String
    val devicesCurrent: String
    val devicesAuthorized: String
    val devicesLaptop: String
    val devicesUnnamed: String
    fun devicesRevoked(name: String): String
    val devicesRevokeFailed: String
    fun devicesRevokeFailedDetail(detail: String): String
    val devicesRevokedAll: String
    val devicesRevokeOthersFailed: String
    fun devicesRevokeOthersFailedDetail(detail: String): String
    val aboutTitle: String
    val aboutWhatThisVersion: String
    val aboutWhatBody: String
    val aboutPrivacyTitle: String
    val aboutPrivacyBody: String
    val aboutLicenses: String
    val aboutLicenseZxing: String
    val aboutLicenseTink: String
    val aboutLicenseNote: String
    val aboutDismissVersionHint: String
    val welcomeTitle: String
    val welcomeBody: String
    val miscUnnamedRoom: String
    val miscServerGone: String
    val miscRoomRefreshHint: String
    val miscSessionExpiredRelogin: String
    val miscNotLoggedInYet: String
    val miscServerRestartHint: String
    val miscSignatureNetworkFailed: String

    // --------------------------------------------------------------- QR sheets and profile IDs (batch 0)
    val serverQrCurrentServer: String
    val serverQrImageDesc: String
    val serverQrScanHint: String
    val serverQrInviteEmpty: String
    val friendMyQrScanHint: String
    val commonNotLoggedIn: String
    val scanChooseFromGallery: String
    val profileIdCopied: String
    val profileIdFixed: String

    // --------------------------------------------------------------- 附件面板与名片（第 1 批）
    val attachPanelCollapse: String
    val friendShareCardHint: String
    val friendShareCardNoUid: String
    val friendShareCardCopied: String
    val friendShareCardEmpty: String

    // --------------------------------------------------------------- 全服公告 / 群公告 / 禁言（第 1 批）
    val announceChannelTitle: String
    val announceInfoText: String
    val announceReadOnly: String

    /** 只读原因：不在服主指定的「公告发布人」名单里。 */
    val announceReadOnlyNotPoster: String

    /** 只读原因：在名单里，但服主关掉了「管理员也能发全服公告」。 */
    val announceReadOnlySwitchOff: String
    val announceConfirmTitle: String
    val announceConfirmText: String
    val announceDontRemind: String
    val announcePublishAll: String
    val announcePostersTitle: String
    val announceAdminCanPost: String
    val announceAdminCanPostSub: String
    fun announceFailed(code: String): String
    val announceMutedBlocked: String
    fun announceRoomsSyncFailed(detail: String): String
    fun announcePostersSaveFailed(detail: String): String
    val noticeTitle: String
    val noticeUpdatedBanner: String
    val noticeEmpty: String
    val noticeEmptyBracket: String
    fun noticeUpdatedBy(name: String): String
    fun noticeReadCount(read: Int, total: Int): String
    val noticeEdit: String
    val noticePublish: String
    val noticeEditBody: String
    val noticeEditHint: String
    val noticeSave: String
    fun noticeLoadFailed(detail: String): String
    fun noticeSaveFailed(detail: String): String
    val noticeOpenRoomInfo: String

    // --------------------------------------------------------------- 禁言倒计时与撤回（第 1 批）
    val muteAllTitle: String
    val muteAllOffCaption: String
    val muteAllPermanentCaption: String
    val muteAllExpired: String
    fun muteAllRemaining(duration: String): String
    fun muteAllSaveFailed(detail: String): String
    fun muteFailed(detail: String): String
    val muteAdjust: String
    val muteAction: String
    fun muteDialogTitle(name: String): String
    val muteOptionUnmute: String
    val muteOptionForever: String
    val muteStateMuted: String
    val muteCountdownPermanent: String
    fun muteCountdownRemaining(duration: String): String

    /**
     * 全员禁言时输入栏那一行：**不是**「你被禁言了」。
     *
     * 全员禁言是管理员对整间房的设置，说成个人处罚会让人以为自己做错了什么；
     * 只有针对某个人的禁言才用 [muteCountdownPermanent] / [muteCountdownRemaining]。
     */
    val muteAllComposer: String

    /** 全员禁言 + 到期时间：「已开启全员禁言，还有 12 分钟」。 */
    fun muteAllComposerRemaining(duration: String): String
    val muteDurationUnderMinute: String
    fun muteDurationMinutes(n: Long): String
    fun muteDurationHours(n: Long): String
    fun muteDurationDays(n: Long): String
    val recallTooLate: String
    val recallDialogTitleMine: String
    val recallDialogTitleOther: String
    val recallAction: String
    val recallBodyMine: String
    val recallBodyOther: String
    val recallDeleteWays: String
    val recallDeleteForMeHint: String

    // --------------------------------------------------------------- 群成员与群主（第 1 批）
    fun memberManage(name: String): String
    val memberNoActions: String
    val memberNoMatch: String
    fun memberFoundCount(n: Int): String
    val memberMe: String
    val groupRoomNotReady: String
    val groupMemberNotReady: String
    val groupTransferOwner: String
    fun groupTransferOwnerTo(name: String): String
    val groupTransferOwnerBody: String
    fun groupTransferConfirmTitle(name: String): String
    fun groupTransferConfirmBody(name: String): String
    val groupTransferAction: String
    fun groupTransferFailed(detail: String): String
    val groupRemoveMemberAction: String
    fun groupRemoveConfirmTitle(name: String): String
    val groupRemoveConfirmBody: String
    val groupRemoveAction: String

    // --------------------------------------------------------------- @所有人（第 1 批）
    val mentionAllToken: String
    val mentionSheetTitle: String
    val mentionSheetBody: String
    fun mentionInsert(token: String): String
    val mentionTooMany: String

    // --------------------------------------------------------------- 用户搜索与加好友（第 1 批）
    val userNoServer: String
    val userServerTooOld: String
    fun userLookupFailedHttp(status: Int): String
    fun userRequestFailedHttp(status: Int): String
    val userSearchHint: String
    val userSearchClear: String
    val userSameServerMember: String
    val userSearchEmptyHint: String
    val friendAddFriendSub: String
    val friendAddByIdTitle: String
    val friendAddByIdHint: String
    val friendFieldNicknameOrId: String
    val friendFieldNicknameOrIdHint: String
    val friendNumericByUid: String
    val friendNicknameFuzzy: String
    val friendLookingUp: String
    val friendLookupById: String
    val friendLookupByNickname: String

    /** 「按昵称找到 N 个账号，请选择」——昵称不唯一，多个命中时让用户自己点。 */
    fun friendMultipleMatches(count: Int): String
    val friendMultipleMatchesHint: String
    val friendPickThis: String
    val friendUnnamedAccount: String
    val friendNoNumericId: String
    val friendDeletedCannotAdd: String
    fun friendSendVerifyTo(name: String): String
    val friendLookupNotFoundId: String
    val friendLookupNotFoundNickname: String
    val friendLookupFailed: String

    // --------------------------------------------------------------- 外观与通知摘要（第 1 批）
    val themeAccentTeal: String
    val themeAccentBlue: String
    val themeAccentPurple: String
    val themeAccentOrange: String
    val themeAccentGreen: String
    val nightModeSystem: String
    val nightModeScheduled: String
    val chatBackgroundFollowTheme: String
    val themeFollowWallpaperMonet: String
    fun themeFollowAccent(name: String): String
    val notifPrefPrivate: String
    val notifSummaryAllOff: String
    val notifSummaryAllOnSoundVibrate: String
    val notifSummaryAllOn: String
    fun notifSummarySomeOn(kinds: String): String
    fun notifGuideFamily(family: String, hint: String): String
    val commonListSeparator: String
    val commonUnknownError: String

    // --------------------------------------------------------------- 服务器生命周期·备份·对话框·ROM 自启（第 2 批）
    val lifecycleRunning: String
    val lifecycleClosed: String
    val lifecycleTitle: String
    val lifecycleNoPlanCaption: String
    val lifecycleClosedCaption: String
    fun lifecycleShutdownAtCaption(date: String): String
    val lifecycleManageCaption: String
    val lifecycleImmediate: String
    val lifecycleShutdownTime: String
    val lifecycleCustomDate: String
    val lifecycleChooseDate: String
    fun lifecycleCustomPickedAt(date: String): String
    val lifecycleNotChosen: String
    fun lifecycleShutdownAtValue(date: String): String
    fun lifecycleExpectedShutdown(date: String): String
    val lifecycleOwnerNote: String
    val lifecycleNoteLabel: String
    val lifecycleMigrateSection: String
    val lifecycleNewServerName: String
    val lifecycleNewServerAddress: String
    val lifecycleMigrateUrlHint: String
    val lifecycleFingerprintOptional: String
    val lifecycleSavePlan: String
    val lifecycleCancelRestore: String
    val lifecycleClosedExplain: String
    val lifecycleConfirmSaveTitle: String
    fun lifecycleConfirmSaveBodyDate(date: String): String
    fun lifecycleConfirmSaveBodyWithDays(date: String, days: Int): String
    val lifecycleConfirmShutdown: String
    val lifecycleImmediateTitle: String
    val lifecycleImmediateBody: String
    val lifecycleCancelConfirmTitle: String
    val lifecycleCancelConfirmBody: String
    val lifecycleCancelAction: String
    val lifecycleCancelDone: String
    fun lifecycleScheduledStatus(label: String): String
    fun lifecycleShutdownAtColon(date: String): String
    val lifecycleNoteHint: String
    val lifecycleSavedImmediate: String
    val lifecycleMarkedClosed: String
    fun lifecyclePlanSaved(label: String): String
    val lifecycleFetchedFailed: String
    val lifecycleNotConnected: String
    val lifecycleUnsupported: String
    val lifecycleSaveFailed: String
    val lifecycleCancelFailed: String
    val lifecycleClosedTitle: String
    val lifecycleSoonTitle: String
    val lifecycleTodayTitle: String
    val lifecycleInOneDayTitle: String
    fun lifecycleInDays(days: Long): String
    val lifecycleClosedBody: String
    val lifecyclePendingBody: String
    val lifecycleNewServer: String
    val lifecycleMigrateAction: String
    val lifecycleViewAnnouncement: String
    val lifecycleJoinNewServerTitle: String
    fun lifecycleFingerprintLine(fingerprint: String): String
    val lifecycleMigrateBody: String
    val lifecycleNeverAskAgain: String
    val urgentTitle: String
    fun urgentPublishedStatus(length: Int): String
    val urgentUnpublished: String
    val urgentPublished: String
    val urgentEntryCaption: String
    val urgentHint: String
    val urgentCurrent: String
    fun urgentPublishedAt(time: String): String
    val urgentWithdrawAction: String
    val urgentContentLabel: String
    val urgentTtlLabel: String
    val urgentTtlForever: String
    val urgentPreviewPlaceholder: String
    val urgentAck: String
    val urgentRepublish: String
    val urgentPublish: String
    val urgentPublishHint: String
    val urgentConfirmPublishTitle: String
    val urgentPublishDone: String
    val urgentConfirmWithdrawTitle: String
    val urgentWithdrawBody: String
    val urgentWithdraw: String
    val urgentWithdrawDone: String
    val urgentPublishFailed: String
    val urgentWithdrawFailed: String
    val urgentServerClosedMessage: String
    val backupTitle: String
    val backupSubtitle: String
    val backupInfoTitle: String
    val backupInfoBody: String
    val backupProcessing: String
    val backupWrongPassword: String
    val backupUnreadable: String
    val backupOpFailed: String
    val backupWritingFile: String
    val backupCannotCreateFile: String
    val backupReadingFile: String
    val backupFileTooBig: String
    val backupCannotReadFile: String
    val backupPasswordMismatch: String
    val backupSelectAtLeastOne: String
    val backupEncrypting: String
    val backupExportSection: String
    val backupCurrentAccount: String
    fun backupAccountLine(account: String): String
    val backupNoCachedRooms: String
    val commonSelectAll: String
    val commonClear: String
    val commonPreview: String
    val backupSetPassword: String
    val backupRepeatPassword: String
    val backupExportAction: String
    fun backupExportedName(file: String): String
    fun backupSizeEntries(size: String, count: Int): String
    fun backupCounts(rooms: Int, messages: Int, keys: Int): String
    val backupWithIdentity: String
    val backupExportLocationNote: String
    val backupImportSection: String
    val backupChooseFile: String
    fun backupSelectedFile(size: String): String
    val backupNoFileSelected: String
    val backupFilePassword: String
    val backupVerifying: String
    val backupMerging: String
    val backupConfirmMerge: String
    fun backupWillImport(rooms: Int, messages: Int): String
    fun backupRoomKeys(count: Int): String
    val backupWithIdentityInline: String
    fun backupExportedAt(time: String, version: String): String
    val backupUnknown: String
    val backupKeysOnlyNotice: String
    fun backupOtherAccountNotice(account: String): String
    val backupMergeRules: String
    val backupMergeDone: String
    val backupMergeNothing: String
    fun backupMergeCounts(rooms: Int, added: Int, updated: Int): String
    fun backupMergeSkipped(dups: Int, keptLocal: Int): String
    val backupKeysSection: String
    val backupKeysExplainer: String
    val backupKeysPassword: String
    val backupExportKeys: String
    fun backupKeysExportedCounts(size: String, keys: Int): String
    val backupKeysExportNote: String
    val backupRestoreKeysAction: String
    val backupKeyFilePassword: String
    val backupRestoringKeys: String
    val backupRestoreKeys: String
    fun backupRestoreDone(ratio: String): String
    val backupIdentityRestored: String
    val backupIdentityMissing: String
    fun backupIdentityLine(state: String, keys: Int): String
    fun backupMissingKeysRooms(rooms: String): String
    val backupExportNote: String
    val backupMismatchTitle: String
    fun backupMismatchBody(account: String): String
    val backupRestoreAnyway: String
    val backupHidePassword: String
    val backupShowPassword: String
    val backupUnknownTime: String
    val dialogNewDm: String
    val dialogChannelName: String
    val dialogDmHint: String
    val dialogChannelHint: String
    val dialogCreateChannel: String
    fun dialogNicknameLine(name: String): String
    val dialogAutoDeleteScopeHint: String
    val dialogAutoDeleteOff: String
    val dialogTransferBody: String
    val romLabelXiaomi: String
    val romHintXiaomi: String
    val romLabelHuawei: String
    val romHintHuawei: String
    val romLabelOppo: String
    val romHintOppo: String
    val romLabelVivo: String
    val romHintVivo: String
    val romLabelMeizu: String
    val romHintMeizu: String
    val romLabelSamsung: String
    val romHintSamsung: String
    val romLabelOther: String
    val romHintOther: String
    val romGuideXiaomi1: String
    val romGuideXiaomi2: String
    val romGuideXiaomi3: String
    val romGuideXiaomi4: String
    val romGuideHuawei1: String
    val romGuideHuawei2: String
    val romGuideHuawei3: String
    val romGuideOppo1: String
    val romGuideOppo2: String
    val romGuideOppo3: String
    val romGuideVivo1: String
    val romGuideVivo2: String
    val romGuideVivo3: String
    val romGuideMeizu1: String
    val romGuideMeizu2: String
    val romGuideSamsung1: String
    val romGuideSamsung2: String
    val romGuideOther1: String
    val romGuideOther2: String
    val romBatteryOptimizationList: String
    val romAppDetails: String

    // --------------------------------------------------------------- 备份容器·密钥健康·私密聊天·全局搜索（第 3 批）
    fun backupErrInitCipher(detail: String): String
    fun backupErrKdf(detail: String): String
    val backupErrNoPayloadData: String
    val backupErrHeaderTampered: String
    val backupPasswordEmpty: String
    fun backupPasswordTooShort(min: Int): String
    val backupPasswordOnlySpaces: String
    val backupFormatTooShort: String
    val backupFormatNoSeparator: String
    val backupFormatHeaderIncomplete: String
    val backupFormatHeaderEmpty: String
    val backupFormatNotAegisbak: String
    val backupFormatVersionUnreadable: String
    val backupFormatVersionInvalid: String
    fun backupFormatNewerApp(version: Int): String
    fun backupFormatUnknownLine(line: String): String
    fun backupFormatDuplicateField(field: String): String
    fun backupFormatUnsupportedAlgorithm(algorithm: String): String
    fun backupFormatUnsupportedKdf(kdf: String): String
    val backupFormatIterationsInvalid: String
    val backupFormatSaltInvalid: String
    val backupFormatNonceInvalid: String
    val backupFormatPayloadLengthInvalid: String
    fun backupFormatTruncated(expected: Int, actual: Int): String
    val backupFormatCreatedAtInvalid: String
    val backupFormatChecksumMissing: String
    val backupFormatChecksumMismatch: String
    fun backupFormatMissingField(field: String): String
    fun backupFormatInvalidField(field: String): String
    fun backupFormatBadBase64(field: String): String
    fun backupFormatIterationsOutOfRange(iterations: Int): String
    val backupKindFull: String
    val backupKindKeys: String
    fun backupFormatUnknownKind(tag: String): String
    val backupStrengthTooShortLabel: String
    val backupStrengthTooShortHint: String
    val backupStrengthWeakLabel: String
    val backupStrengthWeakHint: String
    val backupStrengthFairLabel: String
    val backupStrengthFairHint: String
    val backupStrengthStrongLabel: String
    val backupStrengthStrongHint: String
    fun backupAccountMismatch(account: String): String
    val backupScopeAllLabel: String
    val backupScopeAllHint: String
    val backupScopeSelectedLabel: String
    val backupScopeSelectedHint: String
    val backupScopeKeysOnlyLabel: String
    val backupScopeKeysOnlyHint: String
    val backupErrNothingToExport: String
    val backupErrKeysArchiveNeedsRestore: String
    val backupErrNoKeysInArchive: String
    val backupErrIdentityUnusable: String
    val backupPayloadBadMagic: String
    fun backupPayloadVersionUnsupported(version: Int): String
    val backupPayloadBadKind: String
    val backupPayloadTruncated: String
    fun backupPayloadBadCount(count: Int): String
    fun backupPayloadBadStringLength(length: Int): String
    fun backupPayloadTrailingBytes(count: Int): String
    fun keyHealthRatio(decryptable: Int, encrypted: Int): String
    val keyHealthNoteNoEncrypted: String
    val keyHealthNoteMethod: String
    val secretChatKeySection: String
    val secretChatAutoResendTitle: String
    val secretChatAutoResendOn: String
    val secretChatAutoResendOff: String
    val secretChatAutoResendNote: String
    val secretChatSweepNow: String
    val secretChatNotLoggedIn: String
    val secretChatIntroBody: String
    val secretChatE2eeLine: String
    val secretChatKeyMissingTitle: String
    val secretChatKeyMissingApplying: String
    val secretChatKeyMissingApply: String
    val secretChatKeyMissingBody: String
    fun secretChatSummaryLine(sender: String, summary: String): String
    val secretChatInfoTitle: String
    val secretChatOnlyTheseDevices: String
    val secretChatPrivacySection: String
    val secretChatScreenProtectTitle: String
    val secretChatScreenProtectOn: String
    val secretChatScreenProtectOff: String
    val secretChatCannotDetect: String
    val secretChatCaptureNotice: String
    val secretChatPrivacySaving: String
    val secretChatPrivacyLimit: String
    val chatSearching: String
    val chatSearchConversation: String
    val chatSearchInitial: String
    fun chatSearchUsersSection(n: Int): String
    val chatSearchNoFriends: String
    val chatSearchExactLookup: String
    val chatSearchFriendRequestSent: String
    fun chatSearchRoomsSection(n: Int): String
    val chatSearchNoConversations: String
    val chatSearchNoChatWithThem: String
    val chatSearchFilterText: String
    val chatSearchFilterImage: String
    val chatSearchFilterFile: String
    val chatSearchFilterVoice: String
    val chatSearchRangeWeek: String
    val chatSearchRangeMonth: String
    val chatSearchRangeYear: String
    fun chatIndexStatsKeystore(n: Int, size: String): String

    // --------------------------------------------------------------- UID 登录与注册提醒（task-40）
    /**
     * 登录框的 label：**只认注册顺序数字 ID**。
     *
     * 服务端仍然支持 `{nickname, password}` 老请求体（老客户端兼容），但本客户端
     * 不再走那条路：昵称可以重名/改名，登录标识只保留唯一的数字 ID。
     */
    val authIdentifierLabel: String
    /** 登录框的 placeholder 示例（一个数字 ID）。 */
    val authIdentifierHint: String
    /** 登录框下方的说明：为什么只能用数字 ID、去哪儿看它。 */
    val authIdentifierNumericHint: String
    /** 登录框空的校验提示。 */
    val authIdentifierRequired: String
    /** 登录框里出现非数字字符的校验提示。 */
    val authIdentifierDigitsOnly: String
    /** 注册成功弹窗标题。 */
    val uidRememberTitle: String
    /** 注册成功弹窗正文：ID 从哪来、有什么用、不能改。 */
    val uidRememberBody: String
    /** 注册成功弹窗主按钮：我记住了。 */
    val uidRememberConfirm: String

    // --------------------------------------------------------------- 设备迁移（换手机，0.1.6）
    /** 我的 → 设备管理里的那一行。 */
    val migrateEntryTitle: String
    /** 那一行的说明。 */
    val migrateEntrySubtitle: String
    /** 迁移页标题。 */
    val migrateTitle: String
    /** 迁移页副标题：两台手机并排、二维码 + 6 位口令。 */
    val migrateSubtitle: String
    /** 首页大卡片标题：服务器看不到内容。 */
    val migrateIntroTitle: String
    /** 首页大卡片正文：.aegisbak 加密包 + 服务器只当中转。 */
    val migrateIntroBody: String
    /** 角色卡：这台是旧手机。 */
    val migrateRoleOldTitle: String
    val migrateRoleOldBody: String
    /** 角色卡：这台是新手机。 */
    val migrateRoleNewTitle: String
    val migrateRoleNewBody: String
    /** 旧设备：开始迁移。 */
    val migrateStartAction: String
    /** 「迁移码」标签。 */
    val migrateCodeLabel: String
    /** 迁移码的输入提示。 */
    val migrateCodeHint: String
    /** 「口令」标签。 */
    val migratePasscodeLabel: String
    /** 口令的输入提示（6 位数字）。 */
    val migratePasscodeInputHint: String
    /** 「口令只当面给对方」提示。 */
    val migratePasscodeHint: String
    /** 二维码下方的操作提示。 */
    val migrateQrHint: String
    /** 扫到的不是迁移二维码。 */
    val migrateScanNotOurs: String
    /** 剩余有效时间。 */
    fun migrateExpiresIn(seconds: Int): String
    /** 旧设备：等新设备接管。 */
    val migrateWaitingTitle: String
    val migrateWaitingBody: String
    /** 旧设备：正在打包。 */
    val migratePacking: String
    /** 旧设备：正在上传。 */
    val migrateUploadingTitle: String
    /** 「已传 / 总量」。 */
    fun migrateProgressLabel(sent: String, total: String): String
    /** 上传中：暂停。 */
    val migratePauseAction: String
    /** 上传中：继续（断点续传）。 */
    val migrateResumeAction: String
    /** 上传中/等待中：取消这次迁移。 */
    val migrateCancelAction: String
    /** 旧设备：已上传完，等新设备取走。 */
    val migrateUploadedTitle: String
    val migrateUploadedBody: String
    /** 完成页标题（两端共用）。 */
    val migrateDoneTitle: String
    /** 旧设备的完成页正文（带字节数）。 */
    fun migrateDoneOldBody(bytes: String): String
    /** 新设备的完成页正文。 */
    val migrateDoneNewBody: String
    /** 新设备：扫码页标题。 */
    val migrateScanTitle: String
    /** 新设备：扫码页提示。 */
    val migrateScanHint: String
    /** 新设备：用相机扫。 */
    val migrateScanAction: String
    /** 新设备：改成手动输入。 */
    val migrateManualAction: String
    /** 新设备：确认接管。 */
    val migrateAcceptAction: String
    /** 新设备：正在 accept。 */
    val migrateAccepting: String
    /** 新设备：正在下载中转包。 */
    val migrateDownloadingTitle: String
    /** 新设备：正在导入 + 校验。 */
    val migrateImporting: String
    /** 对方设备一行。 */
    fun migratePeerLine(name: String): String
    /** 旧设备离线时的说明（接管照样有效）。 */
    val migrateOldDeviceOffline: String
    /** 二维码指向另一台服务器时的提示。 */
    fun migrateServerMismatch(host: String): String
    /** 校验报告标题。 */
    val migrateReportTitle: String
    /** 「身份密钥 1/1」。 */
    fun migrateReportIdentityLine(ok: Int, total: Int): String
    /** 「房间密钥 12/12」。 */
    fun migrateReportRoomKeysLine(ok: Int, total: Int): String
    /** 「消息 3204/3204 条」。 */
    fun migrateReportMessagesLine(imported: Int, total: Int): String
    /** 「缺密钥的会话」。 */
    val migrateReportMissingTitle: String
    /** 没有缺密钥的会话。 */
    val migrateReportMissingNone: String
    /** 「3 条缺密钥：A、B、C」。 */
    fun migrateReportMissingLine(count: Int, rooms: String): String
    /** 失败页：重试。 */
    val migrateRetryAction: String
    /** 失败/完成页：重新开始。 */
    val migrateRestartAction: String
    /** 取消确认弹窗。 */
    val migrateCancelConfirmTitle: String
    val migrateCancelConfirmBody: String
    val migrateCancelConfirmAction: String
    /** 口令为空。 */
    val migratePasscodeRequired: String
    /** 口令位数不对。 */
    fun migratePasscodeFormat(length: Int): String
    /** 码过期（失效，重新生成）。 */
    val migrateErrorExpired: String
    /** 码无效/格式不对。 */
    val migrateErrorCodeInvalid: String
    /** 另一台设备已经接管。 */
    val migrateErrorUsed: String
    /** 别人的码 / 不是同一账号。 */
    val migrateErrorNotOwner: String
    /** 旧设备自己 accept。 */
    val migrateErrorSameDevice: String
    /** 还没有新设备接管。 */
    val migrateErrorNotAccepted: String
    /** 已完成，不能取消。 */
    val migrateErrorAlreadyCompleted: String
    /** 上传偏移不符（可续传）。 */
    val migrateErrorOffset: String
    /** 包超过 200MB。 */
    val migrateErrorTooLarge: String
    /** Content-Type 不合法。 */
    val migrateErrorInvalidType: String
    /** 旧设备还没上传。 */
    val migrateErrorBlobMissing: String
    /** 上传中断（可从断点继续）。 */
    val migrateErrorAborted: String
    /** 被取消。 */
    val migrateErrorCancelled: String
    /** 口令不对，开不了包。 */
    val migrateErrorPasscode: String
    /** 包损坏/不是 .aegisbak。 */
    val migrateErrorArchive: String
    /** 打包失败（本机）。 */
    val migrateErrorPack: String
    /** 网络问题。 */
    val migrateErrorNetwork: String
    /** 登录失效。 */
    val migrateErrorSession: String
    /** 兜底：未知错误码。 */
    fun migrateErrorUnknown(code: String): String

    // --------------------------------------------------------------- 通用组件·消息气泡·加密提示（第 4 批）
    val e2eeTitleCannotEncrypt: String
    val e2eeTitleCannotDecrypt: String
    val e2eeTitleCertFailed: String
    val e2eeTitleMissingKey: String

    // --------------------------------------------------------------- 消息操作·好友验证·邀请成员·语音·注销账号（第 4 批）
    fun msgPreview(sender: String, summary: String): String
    fun msgForwardPreview(sender: String, summary: String): String
    val friendAddTitle: String
    val friendAddByNicknameHint: String
    fun chatMembersCurrent(n: Int): String

    // --------------------------------------------------------------- 好友资料页·好友设置·私密聊天入口·在线状态（第 4 批）
    fun friendSecretChatFailed(detail: String): String
    val friendSecretChatCreated: String
    val friendSecretChatStarting: String
    val friendSecretChatStart: String
    val friendSecretChatSub: String
    fun friendUidHint(uid: String): String
    fun friendRemarkLabel(remark: String): String
    val friendLastSeenJustNow: String
    fun friendLastSeenDate(date: String): String

    // --------------------------------------------------------------- 通话：权限·信令·媒体降级·结束原因（第 4 批）
    val callPermissionJoin: String
    val callActionStartVoice: String
    val callActionStartVideo: String
    val callCameraErrorUnknown: String
    val callCameraDisconnected: String
    val callCameraFrozen: String
    val callEngineReleased: String
    fun callEngineStartFailed(detail: String): String
    val callVideoInitFailedNoGl: String
    val callRtcInitFailedNoFactory: String
    val callPeerConnectionCreateFailed: String
    val callEglUnavailable: String
    fun callApplyAnswerFailed(detail: String): String
    val callAddIceFailed: String
    fun callSwitchCameraFailed(detail: String): String
    fun callCameraInitFailed(detail: String): String
    val callNoCamera: String
    val callVideoChannelNotReady: String
    val callGraphicsUnavailable: String
    fun callCameraStartFailed(detail: String): String
    fun callCameraUnavailableReason(reason: String): String
    /** 权限被拒时的提示：视频通话继续，只是不推本地画面。 */
    val callLocalVideoPermissionDenied: String
    /** 摄像头被其它应用占用时的提示。 */
    val callLocalVideoInUse: String
    /** 摄像头启动失败（OEM/驱动）时的提示。 */
    val callLocalVideoFailed: String
    /** 本地预览占位里的那一行字。 */
    val callLocalVideoPlaceholder: String
    /** 用户主动关掉摄像头时占位里的那一行字。 */
    val callLocalVideoOff: String
    /** 摄像头不可用时再按「开摄像头」的提示。 */
    val callCameraStillUnavailable: String

    // --------------------------------------------------------------- 版本不一致（服务端 / 客户端 0.1.9）
    /** 「版本」分区标题（设置 → 关于）。 */
    val versionSection: String
    /** 「本机 0.1 · 本服务器 0.1.9」。 */
    fun versionAboutLine(client: String, server: String): String
    /** 服务器没报版本时的占位。 */
    val versionServerUnknown: String
    /** 设置 → 关于 →「重新检查」。 */
    val versionRecheck: String
    /** 检查进行中。 */
    val versionRechecking: String
    /** 重新检查成功：服务器版本 X。 */
    fun versionRecheckOk(server: String): String
    /** 阻断式弹窗标题（客户端太旧）。 */
    val versionBlockedTitle: String
    /** 阻断式弹窗正文：服务器需要 X，你是 Y。 */
    fun versionBlockedBody(required: String, client: String): String
    /** 阻断式弹窗「去更新」。 */
    val versionBlockedUpdate: String
    /** 阻断式弹窗「退出登录」。 */
    val versionBlockedLogout: String
    /** 点「去更新」后的说明：从哪拿包、数据不会丢。 */
    fun versionUpdateHint(client: String, required: String): String
    /** 非阻断：服务器已升级。 */
    val versionAheadTitle: String
    /** 非阻断：服务器已升级到 X，客户端 Y。 */
    fun versionAheadBody(server: String, client: String): String
    /** 「查看差异」。 */
    val versionAheadDetails: String
    /** 差异列表的小标题（服务器更新时）。 */
    val versionAheadDetailsLabel: String
    /** 非阻断：服务器较旧。 */
    val versionBehindTitle: String
    /** 非阻断：服务器 X 较旧，客户端 Y 部分功能不可用。 */
    fun versionBehindBody(server: String, client: String): String
    /** 「查看受影响功能」。 */
    val versionBehindDetails: String
    /** 差异列表的小标题（服务器较旧时）。 */
    val versionBehindDetailsLabel: String
    /** 版本一致时的说明。 */
    val versionCompatible: String
    /** 服务器 feature id → 用户能看懂的名字（不认识的 id 走兜底）。 */
    fun versionFeatureLabel(id: String): String

    // --------------------------------------------------------------- 通话界面（第 4 批）
    val callAcceptHintMicOnly: String
    val callAcceptHintMicCamera: String

    // --------------------------------------------------------------- 通知·后台同步·连接状态·未发送队列（第 4 批）
    fun notifTitleWithRoom(sender: String, room: String): String
    fun notifTitleBody(title: String, body: String): String
    fun notifNewMessagesAtLeast(n: Int): String
    val notifOneNewMessage: String
    fun bgSyncingAtLeast(n: Int): String
    fun bgSyncingCount(n: Int): String
    val replyOriginalDeleted: String

    // --------------------------------------------------------------- 界面语言（第 4 批）
    val langFollowSystem: String

    // --------------------------------------------------------------- 群扩展接线（0.1.10）
    // 群文件 / 精华消息 / 群投票 / 群名片的**宿主**文案（界面内部的文案在
    // ui/RoomFilesScreen.kt 的 GroupExtrasStrings，换 i18n 是另一件事）。
    /** 长按消息菜单：设为精华（creator/admin 才出现）。 */
    val msgHighlight: String
    /** 长按菜单里，已经在精华里的消息改成「移出精华」。 */
    val msgUnhighlight: String
    /** 设为精华成功。 */
    val msgHighlightedToast: String
    /** 移出精华成功。 */
    val msgUnhighlightedToast: String
    /** 聊天页消息列表上方的群投票段落标题（投票是独立资源，不进消息流）。 */
    val groupPollsTitle: String
    /** 群投票发布成功。 */
    val pollPublishedToast: String
    /** 群投票被（管理员或到期）结束。 */
    val pollClosedToast: String
    /** 群名片保存成功。 */
    val groupCardNameSavedToast: String

    // -- 服务器状态 / 服务器管理 / 服务器管理员（设置页重构）-----------

    val serverStatusSection: String
    val serverStatusName: String
    val serverStatusVersion: String
    val serverStatusOnline: String
    val serverStatusMembers: String
    val serverStatusMessages: String
    val serverStatusStorage: String
    val serverStatusRetention: String
    val serverStatusRetentionForever: String
    val serverStatusLowBandwidth: String
    val serverStatusLowBandwidthOn: String
    val serverStatusLowBandwidthOff: String
    val serverStatusReadOnly: String
    val serverStatusUnknown: String
    val serverStatusRuntime: String
    val serverStatusRuntimeSub: String
    val serverManageShutdown: String
    val serverStatusShutdown: String
    val serverManageSection: String
    val serverManageAnnounce: String
    val serverManageAnnounceSub: String
    val serverManageAnnounceBlocked: String
    val serverManageTransfer: String
    val serverManageTransferSub: String
    val serverManageAdmins: String
    val serverManageAdminsSub: String
    val serverManageInvite: String
    val serverManageInviteSub: String
    val serverAdminTitle: String
    val serverAdminExplain: String
    val serverAdminSearchTitle: String
    val serverAdminSearchHint: String
    val serverAdminSearching: String
    val serverAdminNotFound: String
    val serverAdminGrant: String
    val serverAdminRevoke: String
    val serverAdminEmpty: String
    val serverAdminListTitle: String
    val serverAdminMe: String
    fun serverAdminGranted(name: String): String
    fun serverAdminRevoked(name: String): String
    val serverAdminIsOwner: String
    val serverAdminPowerTitle: String
    val serverAdminPowerOn: String
    val serverAdminPowerOff: String
    val serverAdminNotConnected: String
    val serverAdminPickFirst: String
    val serverTransferExplain: String
    val serverTransferHint: String
    val serverTransferWarn: String
    val serverTransferSelf: String
    val serverTransferConfirm: String
    val serverInviteExplain: String
    val serverInviteSend: String
    val serverInviteSent: String
    val serverInviteLinkTitle: String
    val serverInviteCopy: String
    val serverInviteCopied: String

    // -- 0.1.11 设置结构：设置页分组 + 服务器状态页 / 服务器管理页 --------
    //
    // 用户的说法是「设置里分为服务器那一类」，所以设置页第一组固定是「服务器」，
    // 组里只有两行入口：服务器状态（只读事实）与服务器管理（能改东西）。下面几组
    // 是账号 / 隐私 / 通知 / 外观 / 多语言 / 关于。

    val settingsGroupServer: String
    val settingsGroupAccount: String
    val settingsGroupPrivacy: String
    val settingsGroupNotify: String
    val settingsGroupAppearance: String
    val settingsGroupLanguage: String
    val settingsGroupAbout: String

    /** 设置页「服务器状态 →」那一行的副标题（一句话说清这一页有什么）。 */
    val serverStatusSectionSub: String
    /** 服务器状态页顶部说明：这里只有只读事实，改动在「服务器管理」。 */
    val serverStatusPageIntro: String
    val serverStatusGroupInfo: String
    val serverStatusGroupUsage: String
    val serverStatusGroupState: String
    /** 服务器地址（登录时填的那个 `baseUrl` / IP）。 */
    val serverStatusAddress: String
    /** 带宽（`GET /admin/stats.bandwidth`，服务端进程内累加，重启清零）。 */
    val serverStatusBandwidth: String
    fun serverStatusBandwidthValue(bytesIn: String, bytesOut: String): String
    /** 运行时长（`admin/stats.uptimeSeconds`）。 */
    val serverStatusUptime: String
    /** 健康度：由 CPU / 内存 / 存储 / 连接 / 关停计划合成的一句话结论。 */
    val serverStatusHealth: String
    val serverStatusHealthGood: String
    val serverStatusHealthWarn: String
    val serverStatusHealthBad: String
    fun serverStatusHealthDetail(cpu: Int, memory: Int): String
    /** 服务器状态页最底下那条：进服主的实时运行面板（CPU / 内存 / 会话明细）。 */
    val serverStatusRuntimePanel: String

    /** 设置页「服务器管理 →」那一行的副标题。 */
    val serverManageSectionSub: String
    /** 服务器管理页顶部说明：服务器级操作全在这一页，每项只有一个入口。 */
    val serverManagePageIntro: String
    val serverManageGroupAnnounce: String
    val serverManageGroupMembers: String
    val serverManageGroupConfig: String
    val serverManageLowBandwidth: String
    val serverManageLowBandwidthSub: String
    val serverManageSettings: String
    val serverManageSettingsSub: String
    /** 服务器管理员（非服主）在这一页能做什么（服主专属项不渲染）。 */
    val serverManageAdminScope: String

    // ---- 0.1.13 名片消息（kind = card）--------------------------------------

    /** 名片选择层标题。 */
    val cardPickerTitle: String
    /** 名片选择层说明：按昵称或数字 ID 搜；昵称可能重复，从候选里选。 */
    val cardPickerHint: String
    /** 名片选择层搜索框的占位符。 */
    val cardPickerSearchHint: String
    /** 名片选择层：搜不到人。 */
    val cardPickerEmpty: String
    /** 名片气泡里「打招呼」按钮（已经是好友时）。 */
    val cardGreet: String
    /** 名片气泡里「加好友」按钮（还不是好友时）。 */
    val cardAddFriend: String
    /** 加好友成功后的提示。 */
    val cardFriendRequestSent: String
    /** 名片上的目标已注销/查不到时，气泡退回的那行说明。 */
    val cardTargetGone: String
}
