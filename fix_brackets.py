import re
files = ['app/src/main/java/com/example/zamanlayici/ActivePaymentsAdapter.kt', 'app/src/main/java/com/example/zamanlayici/PaymentListAdapter.kt', 'app/src/main/java/com/example/zamanlayici/UpcomingPaymentListAdapter.kt', 'app/src/main/java/com/example/zamanlayici/PastPaymentsAdapter.kt']
for f in files:
    with open(f, 'r', encoding='utf-8') as file: content = file.read()
    content = content.replace('binding.tvAmountTry.visibility = View.GONE\n                }', 'binding.tvAmountTry.visibility = View.GONE')
    with open(f, 'w', encoding='utf-8') as file: file.write(content)
