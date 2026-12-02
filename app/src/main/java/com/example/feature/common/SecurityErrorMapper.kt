package com.example.feature.common

import com.example.core.common.PersianFormatter
import com.example.core.common.SecurityError

/**
 * Maps internal SecurityError instances to safe, user-facing Persian messages.
 * Never leaks cryptographic internals, key lengths, stack traces, or implementation details.
 */
object SecurityErrorMapper {
    fun toPersianMessage(error: SecurityError): String = when (error) {
        SecurityError.InvalidPassword ->
            "رمز اصلی نادرست است. لطفاً دوباره بررسی کنید."
        SecurityError.InvalidRecoveryKey ->
            "کلید بازیابی واردشده معتبر نیست یا با این گاوصندوق مطابقت ندارد."
        SecurityError.AuthenticationFailed ->
            "تایید اصالت اطلاعات انجام نشد. کلید نادرست است یا بسته آسیب دیده است."
        SecurityError.KeystoreInvalidated ->
            "به دلیل تغییر تنظیمات بیومتریک گوشی، کلید اثر انگشت باطل شد. لطفاً با رمز اصلی وارد شوید."
        SecurityError.KeystoreNotConfigured ->
            "ورود بیومتریک برای این گاوصندوق فعال نشده است."
        SecurityError.KeystoreUnavailable ->
            "سخت‌افزار امنیتی دستگاه موقتاً در دسترس نیست. از رمز اصلی استفاده کنید."
        SecurityError.BiometricCancelled ->
            "احراز هویت بیومتریک لغو شد. می‌توانید از رمز اصلی استفاده کنید."
        SecurityError.BiometricUnavailable ->
            "حسگر بیومتریک در دسترس نیست. لطفاً رمز اصلی را وارد کنید."
        SecurityError.ConcurrentAuthInProgress ->
            "عملیات ورود در حال انجام است، لطفاً چند لحظه صبر کنید."
        SecurityError.SetupNotConfirmed ->
            "مراحل راه‌اندازی اولیه و تایید کلید بازیابی تکمیل نشده است."
        SecurityError.SessionExpired ->
            "مدت زمان نشست امن به پایان رسید. لطفاً دوباره وارد شوید."
        is SecurityError.RateLimited ->
            PersianFormatter.toPersianDigits(
                "تعداد تلاش‌های ناموفق زیاد بوده است. لطفاً ${error.remainingSeconds} ثانیه صبر کنید."
            )
        is SecurityError.WeakPassword -> error.reason
        SecurityError.VaultNotInitialized ->
            "هنوز گاوصندوقی ایجاد نشده است."
        SecurityError.VaultAlreadyInitialized ->
            "گاوصندوق از قبل راه‌اندازی شده است."
        SecurityError.VaultLocked ->
            "گاوصندوق قفل است. ابتدا احراز هویت کنید."
        SecurityError.CorruptedPayload,
        SecurityError.UnsupportedFormatVersion,
        SecurityError.InvalidKeyLength,
        SecurityError.InvalidNonceLength ->
            "ساختار امنیتی داده معتبر نیست."
        is SecurityError.ValidationFailed ->
            "ورودی نامعتبر است. لطفاً مقادیر را بررسی کنید."
        SecurityError.ItemNotFound ->
            "آیتم مورد نظر در گاوصندوق یافت نشد."
        SecurityError.FolderNotFound ->
            "پوشه مورد نظر یافت نشد."
        SecurityError.FolderNotEmpty ->
            "این پوشه دارای محتواست. برای حذف آن باید حذف همراه با محتوا را تایید کنید."
        SecurityError.FolderCycleDetected ->
            "امکان انتقال پوشه به درون خودش یا زیرپوشه‌هایش وجود ندارد."
        SecurityError.OperationCancelled ->
            "عملیات به دلیل قفل شدن گاوصندوق یا لغو نشست متوقف شد."
        SecurityError.IntegrityCheckFailed ->
            "بررسی اصالت و یکپارچگی داده ناموفق بود؛ ممکن است فایل یا بسته رمزنگاری‌شده آسیب دیده باشد."
        SecurityError.UnsupportedFileFormat ->
            "فرمت فایل انتخاب‌شده پشتیبانی نمی‌شود یا ساختار فایل معتبر نیست."
        is SecurityError.InternalCryptoError ->
            "خطایی در پردازش امنیتی رخ داد. لطفاً دوباره تلاش کنید."
        is SecurityError.StorageError ->
            "خطا در ذخیره‌سازی آفلاین. فضای دستگاه را بررسی کنید."
    }
}
