import {createApp} from 'vue'
import App from './App.vue'
import {msg} from './api'
import './style.css'
import './reading.css'
const app=createApp(App)
app.config.errorHandler=(error)=>{msg(error.message);console.error(error)}
app.mount('#app')
