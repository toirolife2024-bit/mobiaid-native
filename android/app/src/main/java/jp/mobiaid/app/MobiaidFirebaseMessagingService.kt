package jp.mobiaid.app

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/** FCM（Google の通知の仕組み）で届いた合図を受け取る */
class MobiaidFirebaseMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        NotificationPresenter.show(this, message.data)
    }

    // 送り先（トークン）が変わっても、ここからは送らない。次にアプリを開いたとき、ログイン中の人として登録し直す
}
