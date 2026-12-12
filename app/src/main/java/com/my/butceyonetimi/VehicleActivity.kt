package com.my.butceyonetimi

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.core.view.GravityCompat
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import coil.load
import coil.transform.CircleCropTransformation
import com.my.butceyonetimi.databinding.ActivityVehicleBinding
import com.google.firebase.auth.FirebaseAuth
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class VehicleActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVehicleBinding
    private val auth = FirebaseAuth.getInstance()

    @Inject
    lateinit var syncManager: SyncManager

    private var lastBackPressTime: Long = 0

    private val vehicleBottomDestinations = setOf(
        R.id.vehicleHomeFragment,
        R.id.vehicleMaintenanceFragment,
        R.id.vehicleExpenseFragment,
        R.id.vehicleSummaryFragment,
        R.id.vehicleServiceFragment
    )

    override fun attachBaseContext(newBase: Context) {
        val prefs = newBase.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val fontScale = prefs.getFloat(Constants.KEY_FONT_SCALE, 1.0f)

        val configuration = android.content.res.Configuration(newBase.resources.configuration)
        configuration.fontScale = fontScale
        val newContext = newBase.createConfigurationContext(configuration)
        super.attachBaseContext(newContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        SettingsFragment.applyThemeToActivity(this)
        super.onCreate(savedInstanceState)
        binding = ActivityVehicleBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbarVehicle)
        
        val navHostFragment = supportFragmentManager
            .findFragmentById(R.id.vehicle_nav_host_fragment) as NavHostFragment
        val navController = navHostFragment.navController
        
        binding.vehicleBottomNav.setupWithNavController(navController)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                syncManager.isVehicleAuthorizedFlow.collect { isAuthorized ->
                    if (!isAuthorized) {
                        binding.vehicleBottomNav.visibility = android.view.View.GONE
                        val currentDest = navController.currentDestination?.id
                        if (currentDest != null && currentDest != R.id.vehicleHomeFragment) {
                            try {
                                navController.navigate(R.id.vehicleHomeFragment)
                            } catch (e: Exception) {}
                            this@VehicleActivity.showCustomToast("Bu aile grubunda araç yönetimi erişim yetkiniz yok.")
                        }
                    } else {
                        binding.vehicleBottomNav.visibility = android.view.View.VISIBLE
                    }
                }
            }
        }

        navController.addOnDestinationChangedListener { _, destination, _ ->
            val isAuthorized = syncManager.isVehicleAuthorizedFlow.value
            if (!isAuthorized && destination.id != R.id.vehicleHomeFragment) {
                try {
                    navController.navigate(R.id.vehicleHomeFragment)
                } catch (e: Exception) {}
                this@VehicleActivity.showCustomToast("Bu aile grubunda araç yönetimi erişim yetkiniz yok.")
            }

            if (destination.id == R.id.vehicleHomeFragment && isAuthorized) {
                binding.btnVehicleVisibilitySettings.visibility = android.view.View.VISIBLE
            } else {
                binding.btnVehicleVisibilitySettings.visibility = android.view.View.GONE
            }
        }

        val toggle = ActionBarDrawerToggle(
            this, binding.drawerLayoutVehicle, binding.toolbarVehicle,
            R.string.navigation_drawer_open, R.string.navigation_drawer_close
        )
        binding.drawerLayoutVehicle.addDrawerListener(toggle)
        toggle.syncState()

        setupDrawerData()

        binding.navViewVehicle.setNavigationItemSelectedListener { menuItem ->
            when (menuItem.itemId) {
                R.id.settingsFragment -> {
                    val intent = Intent(this, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    intent.putExtra("NAVIGATE_TO", R.id.settingsFragment)
                    startActivity(intent)
                    finish()
                }
                R.id.familyGroupFragment -> {
                    val intent = Intent(this, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    intent.putExtra("NAVIGATE_TO", R.id.familyGroupFragment)
                    startActivity(intent)
                    finish()
                }
                R.id.vehicleHomeFragment -> {
                    val intent = Intent(this, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    startActivity(intent)
                    finish()
                }
                R.id.aboutFragment -> {
                    val intent = Intent(this, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    intent.putExtra("NAVIGATE_TO", R.id.aboutFragment)
                    startActivity(intent)
                    finish()
                }
                R.id.nav_updates -> {
                    val intent = Intent(this, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    intent.putExtra("SHOW_UPDATE_DIALOG", true)
                    startActivity(intent)
                    finish()
                }
                R.id.nav_logout -> {
                    val intent = Intent(this, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    intent.putExtra("DO_LOGOUT", true)
                    startActivity(intent)
                    finish()
                }
            }
            binding.drawerLayoutVehicle.closeDrawer(GravityCompat.START)
            true
        }

        binding.toolbarVehicle.navigationIcon?.setTint(android.graphics.Color.BLACK)

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val navHostFragment = supportFragmentManager
                    .findFragmentById(R.id.vehicle_nav_host_fragment) as? NavHostFragment
                val navController = navHostFragment?.navController
                val currentDestination = navController?.currentDestination?.id

                if (binding.drawerLayoutVehicle.isDrawerOpen(GravityCompat.START)) {
                    binding.drawerLayoutVehicle.closeDrawer(GravityCompat.START)
                    return
                }

                val currentFragment = navHostFragment?.childFragmentManager?.primaryNavigationFragment
                if (currentFragment is VehicleSummaryFragment) {
                    if (currentFragment.handleBackPressed()) {
                        return
                    }
                }

                // Eğer alt menü sekmelerinden birindeyse veya geri gidilecek başka fragment yoksa
                val isAtBottomDestination = vehicleBottomDestinations.contains(currentDestination)
                
                if (isAtBottomDestination) {
                    val currentTime = System.currentTimeMillis()
                    if (currentTime - lastBackPressTime < 2000) {
                        // Tüm aktiviteleri sonlandır ve uygulamadan çık
                        finishAffinity()
                    } else {
                        lastBackPressTime = currentTime
                        this@VehicleActivity.showCustomToast("Çıkmak için tekrar dokunun")
                    }
                } else {
                    // Alt menü sekmelerinde değilse normal navigasyon geri gitmeyi dene
                    if (navController == null || !navController.navigateUp()) {
                        // Eğer geri gidilecek bir yer yoksa yine çıkış onayı iste
                        val currentTime = System.currentTimeMillis()
                        if (currentTime - lastBackPressTime < 2000) {
                            finishAffinity()
                        } else {
                            lastBackPressTime = currentTime
                            this@VehicleActivity.showCustomToast("Çıkmak için tekrar dokunun")
                        }
                    }
                }
            }
        })

        supportActionBar?.title = ""
        binding.toolbarVehicle.title = ""

        val toolbarTitle = binding.toolbarVehicle.findViewById<android.widget.TextView>(R.id.toolbar_title_centered_vehicle)
        toolbarTitle.text = "Araç Yönetimi"

        val toolbarTitleContainer = binding.toolbarVehicle.findViewById<android.view.View>(R.id.toolbar_title_container_vehicle)

        val gestureDetector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                val dx = e2.rawX - e1.rawX
                if (velocityY > 300 && dy > 10 && Math.abs(dy) > Math.abs(dx)) {
                    val intent = Intent(this@VehicleActivity, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    val options = android.app.ActivityOptions.makeCustomAnimation(this@VehicleActivity, R.anim.fade_in, R.anim.slide_out_bottom)
                    startActivity(intent, options.toBundle())
                    finish()
                    return true
                }
                return false
            }

            override fun onScroll(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                val dx = e2.rawX - e1.rawX
                if (dy > 10 && Math.abs(dy) > Math.abs(dx)) {
                    val intent = Intent(this@VehicleActivity, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    val options = android.app.ActivityOptions.makeCustomAnimation(this@VehicleActivity, R.anim.fade_in, R.anim.slide_out_bottom)
                    startActivity(intent, options.toBundle())
                    finish()
                    return true
                }
                return false
            }
            override fun onDown(e: android.view.MotionEvent): Boolean = true
        })

        toolbarTitleContainer.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_UP) {
                v.performClick()
            }
            gestureDetector.onTouchEvent(event)
        }

        navController.addOnDestinationChangedListener { _, _, _ ->
            binding.toolbarVehicle.title = ""
            supportActionBar?.title = ""
        }

        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent?.let {
            if (it.hasExtra("NAVIGATE_TO")) {
                val destId = it.getIntExtra("NAVIGATE_TO", -1)
                if (destId != -1) {
                    val navHostFragment = supportFragmentManager
                        .findFragmentById(R.id.vehicle_nav_host_fragment) as NavHostFragment
                    val navController = navHostFragment.navController
                    
                    val navOptions = androidx.navigation.NavOptions.Builder()
                        .setPopUpTo(R.id.vehicleHomeFragment, false)
                        .setLaunchSingleTop(true)
                        .build()
                    
                    try {
                        navController.navigate(destId, null, navOptions)
                    } catch (e: Exception) {
                        navController.navigate(destId)
                    }
                }
            }

            val reminderId = it.getIntExtra("reminder_id", 0)
            val openFragment = it.getStringExtra("open_fragment")
            val isLeadTime = it.getBooleanExtra("is_lead_time", false)

            if (openFragment == "VehicleServiceFragment") {
                val navHostFragment = supportFragmentManager
                    .findFragmentById(R.id.vehicle_nav_host_fragment) as NavHostFragment
                val navController = navHostFragment.navController
                val bundle = Bundle().apply {
                    putInt("reminder_id", reminderId)
                    putBoolean("is_lead_time", isLeadTime)
                }
                
                val navOptions = androidx.navigation.NavOptions.Builder()
                    .setPopUpTo(R.id.vehicleHomeFragment, false)
                    .setLaunchSingleTop(true)
                    .build()
                
                try {
                    navController.navigate(R.id.vehicleServiceFragment, bundle, navOptions)
                } catch (e: Exception) {
                    navController.navigate(R.id.vehicleServiceFragment, bundle)
                }
            }
        }
    }

    private fun setupDrawerData() {
        val headerView = binding.navViewVehicle.getHeaderView(0)
        val tvName = headerView.findViewById<android.widget.TextView>(R.id.tv_user_name)
        val tvEmail = headerView.findViewById<android.widget.TextView>(R.id.tv_user_email)
        val ivProfile = headerView.findViewById<android.widget.ImageView>(R.id.iv_user_photo)
        val tvAppVersion = headerView.findViewById<android.widget.TextView>(R.id.tv_app_version)
        
        val (versionName, versionCode) = try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode else pInfo.versionCode.toLong()
            Pair(pInfo.versionName ?: "1.0.0", code)
        } catch (e: Exception) {
            Pair("?", 0L)
        }
        tvAppVersion?.text = "Sürüm: v$versionName (Build $versionCode)"

        val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val name = prefs.getString(Constants.KEY_USER_NAME, "Misafir Kullanıcı")
        val email = auth.currentUser?.email ?: "Gelir Gider Takip Uygulaması"
        val photoUrl = prefs.getString(Constants.KEY_USER_PHOTO, null)

        tvName.text = name
        tvEmail.text = email
        if (photoUrl != null) {
            ivProfile.load(photoUrl) {
                crossfade(true)
                transformations(CircleCropTransformation())
                placeholder(R.drawable.ic_person)
                error(R.drawable.ic_person)
            }
        } else {
            ivProfile.setImageResource(R.drawable.uygulama_logosu)
        }

        updateNavigationMenu()
    }

    private fun updateNavigationMenu() {
        val isGuest = auth.currentUser == null
        val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val hId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        val menu = binding.navViewVehicle.menu
        val familyItem = menu.findItem(R.id.familyGroupFragment)
        val logoutItem = menu.findItem(R.id.nav_logout)
        val vehicleItem = menu.findItem(R.id.vehicleHomeFragment)

        vehicleItem?.apply {
            title = "Bütçe Yönetimi"
            setIcon(R.drawable.ic_payments_modern)
        }

        if (isGuest) {
            familyItem?.title = "Aile Grubu"
            logoutItem?.title = "Oturum Aç"
            logoutItem?.setIcon(R.drawable.ic_login)
        } else {
            logoutItem?.title = "Oturumu Kapat"
            logoutItem?.setIcon(R.drawable.ic_logout)
            if (!hId.isNullOrEmpty()) {
                familyItem?.title = "Aile Grubu"
            } else {
                familyItem?.title = "Aile Grubu Kur / Katıl"
            }
        }
    }

}
